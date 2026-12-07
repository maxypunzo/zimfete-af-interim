package zw.co.zimfete.afs.service;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import org.apache.poi.ss.usermodel.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import zw.co.zimfete.afs.domain.*;
import zw.co.zimfete.afs.repo.*;

/**
 * Reads a district return (see {@link ExcelExportService#districtReturnTemplate}) and posts every row through
 * the same services as manual capture. Each row is its own transaction; rows whose receipt / voucher number
 * is already on file are skipped, so a clerk re-sending yesterday's rows does no harm.
 */
@Service
public class ExcelImportService {
    public enum Outcome { POSTED, SKIPPED, ERROR }

    public record RowResult(String sheet, int row, Outcome outcome, String message, boolean needsAllocation, Long receiptId,
                            String client, String reference) {
        public RowResult(String sheet, int row, Outcome outcome, String message) {
            this(sheet, row, outcome, message, false, null);
        }
        public RowResult(String sheet, int row, Outcome outcome, String message, boolean needsAllocation, Long receiptId) {
            this(sheet, row, outcome, message, needsAllocation, receiptId, null, null);
        }
    }

    public record ImportResult(List<RowResult> rows) {
        public long count(Outcome o) {
            return rows.stream().filter(r -> r.outcome() == o).count();
        }

        public long getPosted() { return count(Outcome.POSTED); }
        public long getSkipped() { return count(Outcome.SKIPPED); }
        public long getErrors() { return count(Outcome.ERROR); }
        public long getPendingAllocations() { return rows.stream().filter(RowResult::needsAllocation).count(); }
        public List<RowResult> getAttentionRows() { return rows.stream().filter(r -> r.outcome() == Outcome.ERROR).toList(); }
    }

    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
            DateTimeFormatter.ofPattern("d/M/yyyy"), DateTimeFormatter.ofPattern("d-M-yyyy"),
            DateTimeFormatter.ofPattern("d.M.yyyy"), DateTimeFormatter.ISO_LOCAL_DATE, DateTimeFormatter.ofPattern("d/M/yy"));

    private final BranchRepository branches;
    private final ClientRepository clients;
    private final AssetAccountRepository accounts;
    private final ProjectRepository projects;
    private final ReceiptRepository receipts;
    private final ExpenseRepository expenses;
    private final ClientService clientService;
    private final AccountService accountService;
    private final ProjectService projectService;
    private final ReceiptService receiptService;
    private final TransactionTemplate tx;
    private final DataFormatter formatter = new DataFormatter();
    private final DistrictDailyReturnService dailyReturns;

    public ExcelImportService(BranchRepository branches, ClientRepository clients, AssetAccountRepository accounts,
                              ProjectRepository projects, ReceiptRepository receipts, ExpenseRepository expenses,
                              ClientService clientService, AccountService accountService, ProjectService projectService,
                              ReceiptService receiptService, PlatformTransactionManager tm, DistrictDailyReturnService dailyReturns) {
        this.branches = branches;
        this.clients = clients;
        this.accounts = accounts;
        this.projects = projects;
        this.receipts = receipts;
        this.expenses = expenses;
        this.clientService = clientService;
        this.accountService = accountService;
        this.projectService = projectService;
        this.receiptService = receiptService;
        this.tx = new TransactionTemplate(tm);
        this.dailyReturns = dailyReturns;
    }

    public ImportResult importReturn(InputStream in, Long branchId) throws IOException {
        Branch branch = branches.findById(branchId).orElseThrow(() -> new BusinessException("Choose the branch the return is from."));
        List<RowResult> results = new ArrayList<>();
        try (Workbook wb = WorkbookFactory.create(in)) {
            Sheet rec = namedSheet(wb, "Receipts");
            Sheet exp = namedSheet(wb, "Expenditure");
            Sheet daily = namedSheet(wb, "Daily return");
            if (rec == null) {
                List<Sheet> candidates = new ArrayList<>();
                for (Sheet s : wb) if (s != exp && hasReceiptHeaders(columns(s))) candidates.add(s);
                if (candidates.size() > 1) throw new BusinessException("More than one sheet looks like receipts. Name the intended sheet Receipts.");
                if (candidates.size() == 1) rec = candidates.get(0);
            }
            Sheet lists = wb.getSheet(ExcelExportService.BRANCH_CELL_SHEET);
            if (lists != null && lists.getRow(1) != null) {
                String code = text(lists.getRow(1), ExcelExportService.BRANCH_CELL_COL);
                if (code != null && !code.equalsIgnoreCase(branch.getCode())) {
                    throw new BusinessException("This return is " + code + "'s file, but you chose " + branch.getName()
                            + ". Choose the right branch and upload again.");
                }
            }
            if (rec == null && exp == null && daily == null) throw new BusinessException("No Receipts, Expenditure or Daily return sheet found. Use the district return template.");
            if (rec != null) {
                Map<String, Integer> cols = columns(rec);
                // oldest first so members and accounts exist before their later receipts
                if (!hasReceiptHeaders(cols)) throw new BusinessException("The receipts sheet needs Date, Receipt No, Type (or For / Purpose), and Amount columns. Use the district return template.");
                List<Row> rows = dataRows(rec);
                int firstHeader = headerRow(rec);
                rows.removeIf(r -> r.getRowNum() <= firstHeader);
                rows.sort(Comparator.comparing((Row r) -> Optional.ofNullable(safeDate(r, cols.get("date"))).orElse(LocalDate.MAX))
                        .thenComparing(r -> typeOrder(text(r, cols.get("type")))).thenComparingInt(Row::getRowNum));
                for (Row r : rows) results.add(identified(run("Receipts", r, () -> receiptRow(branch, r, cols)), r, cols));
            }
            if (exp != null) {
                Map<String, Integer> cols = columns(exp);
                for (Row r : dataRows(exp)) results.add(identified(run("Expenditure", r, () -> expenseRow(branch, r, cols)), r, cols));
            }
            if (daily != null) {
                Map<String, Integer> cols = columns(daily);
                for (Row r : dataRows(daily)) results.add(run("Daily return", r, () -> dailyRow(branch, r, cols)));
            }
        }
        if (results.isEmpty()) throw new BusinessException("No transaction rows were found. Enter payments on Receipts or Expenditure, or complete Daily return, not the Accounts or Summary reference sheets.");
        results.sort(Comparator.comparing(RowResult::sheet).reversed().thenComparing(RowResult::row));
        return new ImportResult(results);
    }

    private RowResult run(String sheet, Row r, java.util.function.Supplier<RowResult> work) {
        try {
            RowResult res = tx.execute(s -> work.get());
            return res != null ? res : new RowResult(sheet, r.getRowNum() + 1, Outcome.ERROR, "No result");
        } catch (BusinessException e) {
            return new RowResult(sheet, r.getRowNum() + 1, Outcome.ERROR, e.getMessage());
        } catch (RuntimeException e) {
            return new RowResult(sheet, r.getRowNum() + 1, Outcome.ERROR, "Could not post: " + e.getMessage());
        }
    }

    private RowResult identified(RowResult result, Row row, Map<String, Integer> columns) {
        String name = text(row, columns.get("full name"));
        if (name == null) name = (Optional.ofNullable(text(row, columns.get("first name"))).orElse("") + " "
                + Optional.ofNullable(text(row, columns.get("surname"))).orElse("")).trim();
        if (name == null || name.isBlank()) name = text(row, columns.get("account no"));
        if (name == null) name = text(row, columns.get("national id"));
        if (name == null) name = text(row, columns.get("payee"));
        String reference = text(row, columns.get(result.sheet().equals("Receipts") ? "receipt no" : "voucher no"));
        return new RowResult(result.sheet(), result.row(), result.outcome(), result.message(), result.needsAllocation(),
                result.receiptId(), name, reference);
    }

    private RowResult receiptRow(Branch branch, Row row, Map<String, Integer> c) {
        int n = row.getRowNum() + 1;
        LocalDate date = date(row, c.get("date"));
        String receiptNo = text(row, c.get("receipt no"));
        String purpose = text(row, c.get("type"));
        ReceiptType type = returnType(purpose);
        BigDecimal amount = amount(row, c.get("amount"));
        if (date == null) throw new BusinessException("Date is missing or not a date.");
        if (receiptNo == null) throw new BusinessException("Receipt No is required.");
        if (type == null) throw new BusinessException("Type '" + text(row, c.get("type")) + "' is not recognised.");
        if (amount == null || amount.signum() <= 0) throw new BusinessException("Amount is missing.");
        List<Receipt> captured = receipts.findByBranchIdAndReceiptNoIgnoreCaseOrderByIdAsc(branch.getId(), receiptNo);
        if (!captured.isEmpty()) {
            Receipt saved = captured.get(0);
            String account = text(row, c.get("account no"));
            String nationalId = ClientService.normaliseId(text(row, c.get("national id")));
            boolean accountDiffers = false;
            if (account != null) {
                if (saved.getAccount() != null) accountDiffers = !account.equalsIgnoreCase(saved.getAccount().getAccountNo());
                else {
                    AssetAccount stated = accounts.findByAccountNoIgnoreCase(account).orElse(null);
                    accountDiffers = stated == null || saved.getClient() == null
                            || !stated.getClient().getId().equals(saved.getClient().getId());
                }
            }
            if (saved.getPaymentTotal().compareTo(amount) != 0 || !saved.getReceiptDate().equals(date)
                    || captured.stream().noneMatch(r -> r.getType() == type)
                    || accountDiffers
                    || nationalId != null && (saved.getClient() == null || !nationalId.equalsIgnoreCase(saved.getClient().getNationalId())))
                throw new BusinessException("Receipt " + receiptNo + " already exists but its date, amount, type or owner differs. Review the existing receipt; do not change its number to import it again.");
            String payer = text(row, c.get("full name"));
            if (payer == null && text(row, c.get("first name")) != null)
                payer = (text(row, c.get("first name")) + " " + Optional.ofNullable(text(row, c.get("surname"))).orElse("")).trim();
            if (account == null && nationalId == null && payer != null
                    && (saved.getClient() == null || !normal(payer).equals(normal(saved.getClient().getFullName()))))
                throw new BusinessException("Receipt " + receiptNo + " is already captured for a different client. Review its owner before importing.");
            return new RowResult("Receipts", n, Outcome.SKIPPED, "Receipt " + receiptNo + " already captured. Use Allocate deposit on the receipt to change its project.", false, saved.getId());
        }
        String clerk = text(row, c.get("clerk"));
        String method = Optional.ofNullable(text(row, c.get("payment method"))).orElse("Cash");
        BigDecimal openingAllocation = amount(row, c.get("opening allocation"));
        BigDecimal depositAllocation = amount(row, c.get("deposit allocation"));
        if (openingAllocation != null || depositAllocation != null) {
            if (type != ReceiptType.ACCOUNT_OPENING)
                throw new BusinessException("Use ACCOUNT_OPENING for a split opening-fee and deposit payment.");
            String existingNo = text(row, c.get("account no"));
            AssetAccount existing = existingNo == null ? null : accounts.findByAccountNoIgnoreCase(existingNo).orElse(null);
            if (existing == null) throw new BusinessException("Split payments require an existing Account No.");
            BigDecimal projectId = amount(row, c.get("project id"));
            if (projectId == null) throw new BusinessException("Choose Project ID from the Accounts sheet for this split payment.");
            ReceiptRequest split = new ReceiptRequest();
            split.setAccountId(existing.getId());
            try { split.setProjectId(projectId.longValueExact()); }
            catch (ArithmeticException e) { throw new BusinessException("Project ID must be a whole number."); }
            split.setBranchId(branch.getId());
            split.setReceiptNo(receiptNo);
            split.setReceiptDate(date);
            split.setType(type);
            split.setAmount(amount);
            split.setOpeningAllocation(openingAllocation);
            split.setDepositAllocation(depositAllocation);
            split.setPaymentMethod(method);
            split.setCapturedBy(clerk);
            split.setDescription(text(row, c.get("notes")));
            split.setSource("IMPORT");
            Receipt saved = receiptService.record(split);
            return new RowResult("Receipts", n, Outcome.POSTED, "Split physical receipt " + saved.getReceiptNo() + " $" + saved.getPaymentTotal() + " posted.", false, saved.getId());
        }
        String categoryText = text(row, c.get("category"));
        MemberCategory category = MemberCategory.parse(categoryText);
        if (categoryText != null && category == null) throw new BusinessException("Category '" + categoryText + "' is not recognised.");

        // --- find or register the client
        String nid = ClientService.normaliseId(text(row, c.get("national id")));
        String accountNo = upper(text(row, c.get("account no")));
        AssetAccount account = accountNo == null ? null : accounts.findByAccountNoIgnoreCase(accountNo).orElse(null);
        Client client = nid == null ? null : clients.findByNationalIdIgnoreCase(nid).orElse(null);
        if (client == null && account != null) client = account.getClient();
        String first = text(row, c.get("first name"));
        String surname = text(row, c.get("surname"));
        if (first == null) first = text(row, c.get("full name"));
        if (client == null && first != null) {
            List<Client> byName = clients.findByBranchAndFullName(branch.getId(), (first + " " + Optional.ofNullable(surname).orElse("")).trim());
            if (byName.size() == 1) client = byName.get(0);
            if (byName.size() > 1) throw new BusinessException(byName.size() + " clients are called " + first + " " + surname + ": fill in the National ID or Account No.");
        }
        String note = "";
        if (client != null && nid != null && client.getNationalId() != null && !nid.equalsIgnoreCase(client.getNationalId()))
            throw new BusinessException("The supplied National ID does not match this client's existing identity. Verify the client before importing.");
        if (client == null) {
            if (first == null) throw new BusinessException("New client: First Name is needed (and National ID if known).");
            RegistrationRequest reg = new RegistrationRequest();
            reg.setBranchId(branch.getId());
            reg.setFirstName(first);
            reg.setSurname(surname);
            reg.setNationalId(nid);
            reg.setPhone(text(row, c.get("phone")));
            reg.setGender(text(row, c.get("gender")));
            reg.setVillage(text(row, c.get("village")));
            reg.setWard(text(row, c.get("ward")));
            reg.setDistrict(text(row, c.get("district / location")));
            reg.setCategory(category != null ? category : MemberCategory.UNKNOWN);
            reg.setDateRegistered(date);
            reg.setCapturedBy(clerk);
            client = clientService.register(reg, "IMPORT");
            note = "New client " + client.getClientNo() + ". ";
        }
        if (account != null && !account.getClient().getId().equals(client.getId())) {
            throw new BusinessException("Account " + account.getAccountNo() + " belongs to " + account.getClient().getFullName() + ".");
        }

        // --- joining fee / subscription: SACCO members only; a first joining fee enrols the client
        if (type.isMembershipFee() && !client.isSaccoMember()) {
            MemberCategory cat = category != null ? category : client.getCategory();
            if (type != ReceiptType.JOINING_FEE || cat == null || !cat.isVeteranCommunity()) {
                throw new BusinessException(client.getFullName() + " is not a SACCO member. Membership is for the veteran community: "
                        + "put their Category on the joining fee row.");
            }
            MembershipRequest m = new MembershipRequest();
            m.setCategory(cat);
            m.setMemberSince(date);
            m.setPayJoiningFee(false);
            m.setSubsMonths(0);
            clientService.enrol(client.getId(), m, "IMPORT");
            note += "Enrolled as SACCO member (" + cat.getLabel() + "). ";
        }

        ReceiptRequest req = new ReceiptRequest();
        req.setBranchId(branch.getId());
        req.setReceiptDate(date);
        req.setType(type);
        req.setClientId(client.getId());
        req.setAmount(amount);
        req.setReceiptNo(receiptNo);
        req.setPaymentMethod(method);
        req.setCapturedBy(clerk);
        req.setDescription(text(row, c.get("notes")));
        req.setSource("IMPORT");
        BigDecimal months = amount(row, c.get("months (subs)"));
        if (months != null) req.setMonths(months.intValue());

        ProjectRequest asset = assetDetails(row, c, date, clerk);

        if (type == ReceiptType.ACCOUNT_OPENING) {
            if (account == null && accountNo == null) {
                List<AssetAccount> existing = accounts.findByClientIdOrderByOpenedDateDesc(client.getId()).stream()
                        .filter(a -> !a.isClosed()).toList();
                if (existing.size() == 1) account = existing.get(0);
                else if (existing.size() > 1) throw new BusinessException("This client has multiple accounts: fill in Account No for the opening fee.");
            }
            if (account == null) {
                AccountRequest ar = new AccountRequest();
                ar.setAccountNo(accountNo);
                ar.setOpenedDate(date);
                ar.setOpenedBy(clerk);
                ar.setOpeningFeeAmount(amount);
                ar.setOpeningReceiptNo(receiptNo);
                ar.setPaymentMethod(method);
                AssetAccount opened = accountService.open(client.getId(), ar, asset.isEmpty() ? null : asset, "IMPORT");
                return new RowResult("Receipts", n, Outcome.POSTED, note + "Opened account " + opened.getAccountNo() + " for "
                        + client.getFullName() + " ($" + amount + " of $" + AssetAccount.OPENING_FEE + " opening fee).", false,
                        receipts.findByBranchIdAndReceiptNoIgnoreCaseOrderByIdAsc(branch.getId(), receiptNo).get(0).getId());
            }
            req.setAccountId(account.getId()); // a further instalment of the opening fee
        }

        if (type.needsProject()) {
            if (account == null) account = onlyAccount(client, accountNo);
            account = accounts.findForPayment(account.getId()).orElseThrow();
            req.setAccountId(account.getId());
            Long projectId = wholeId(row, c.get("project id"));
            Project p;
            if (projectId != null) {
                p = projects.findById(projectId).orElseThrow(() -> new BusinessException("Project ID not found."));
                if (!p.getAccount().getId().equals(account.getId())) throw new BusinessException("Project ID belongs to a different account.");
                if (asset.getAssetType() != null && p.getAssetType() != asset.getAssetType()) throw new BusinessException("Project ID and Asset Type disagree.");
            } else p = pickProject(account, type, asset);
            if (p == null && type == ReceiptType.ASSET_DEPOSIT && !asset.isEmpty()) {
                p = projectService.create(account.getId(), asset, "IMPORT");
                note += "New project " + p.getAssetLabel() + ". ";
            }
            if (p != null) {
                fillMissingAssetDetails(p, asset);
                req.setProjectId(p.getId());
            }
            if (p == null && type == ReceiptType.ASSET_DEPOSIT) {
                Receipt saved = receiptService.recordImportedDepositPending(req);
                return new RowResult("Receipts", n, Outcome.POSTED, note + "Receipt " + saved.getReceiptNo()
                        + " $" + saved.getAmount() + " saved for " + client.getFullName()
                        + "; project allocation pending. Open the receipt and choose Allocate deposit.", true, saved.getId());
            }
        }
        Receipt saved = receiptService.record(req);
        return new RowResult("Receipts", n, Outcome.POSTED, note + saved.getType().getLabel() + " $" + saved.getAmount()
                + " for " + client.getFullName() + (saved.getProject() != null ? " on " + saved.getProject().getLabel()
                : saved.getAccount() != null ? " on " + saved.getAccount().getAccountNo() : "") + ".", false, saved.getId());
    }

    private ProjectRequest assetDetails(Row row, Map<String, Integer> c, LocalDate date, String clerk) {
        ProjectRequest p = new ProjectRequest();
        String explicit = text(row, c.get("asset type"));
        AssetType inferred = inferredAsset(text(row, c.get("type")));
        p.setAssetType(explicit == null ? inferred : AssetType.parse(explicit));
        if (explicit != null && inferred != null && p.getAssetType() != inferred)
            throw new BusinessException("The payment purpose and Asset Type identify different projects.");
        p.setAssetDescription(text(row, c.get("asset description")));
        if (p.getAssetType() == null) p.setAssetType(inferredAsset(p.getAssetDescription()));
        p.setQuotationCost(amount(row, c.get("quotation cost")));
        p.setTargetDate(safeDate(row, c.get("target date")));
        p.setCreatedDate(date);
        p.setCapturedBy(clerk);
        return p;
    }

    private AssetAccount onlyAccount(Client client, String accountNo) {
        if (accountNo != null) throw new BusinessException("Account " + accountNo + " not found.");
        List<AssetAccount> open = accounts.findByClientIdOrderByOpenedDateDesc(client.getId()).stream()
                .filter(a -> !a.isClosed()).toList();
        if (open.size() == 1) return open.get(0);
        throw new BusinessException(open.isEmpty() ? client.getFullName() + " has no asset finance account yet."
                : client.getFullName() + " has " + open.size() + " accounts: fill in Account No.");
    }

    /** The project a deposit/repayment is for: the only eligible one, or the one matching the asset type given. */
    private Project pickProject(AssetAccount account, ReceiptType type, ProjectRequest asset) {
        List<Project> all = projects.findByAccountIdOrderByIdAsc(account.getId());
        List<Project> eligible = all.stream()
                .filter(p -> type == ReceiptType.LOAN_REPAYMENT ? p.isLoanStarted() : p.getStatus().isPreStart()).toList();
        if (asset.getAssetType() != null) {
            List<Project> match = eligible.stream().filter(p -> p.getAssetType() == asset.getAssetType())
                    .filter(p -> asset.getAssetDescription() == null || p.getAssetDescription() == null
                            || normal(p.getAssetDescription()).equals(normal(asset.getAssetDescription()))).toList();
            if (match.size() == 1) return match.get(0);
            if (match.isEmpty() && type == ReceiptType.ASSET_DEPOSIT) {
                if (all.stream().anyMatch(p -> p.getAssetType() == asset.getAssetType() && !p.getStatus().isPreStart()))
                    throw new BusinessException("A matching project is not accepting deposits. Review its status or specify a different Project ID.");
                return null;
            }
            if (match.size() > 1) throw new BusinessException("Account " + account.getAccountNo() + " has " + match.size() + " "
                    + asset.getAssetType().getLabel() + " projects: capture this one at HQ.");
        }
        if (asset.getAssetDescription() != null) {
            List<Project> match = eligible.stream().filter(p -> p.getAssetDescription() != null
                    && normal(p.getAssetDescription()).equals(normal(asset.getAssetDescription()))).toList();
            if (match.size() == 1) return match.get(0);
            if (match.isEmpty() && type == ReceiptType.ASSET_DEPOSIT) return null;
        }
        if (eligible.size() == 1) return eligible.get(0);
        if (eligible.isEmpty()) {
            if (type == ReceiptType.ASSET_DEPOSIT && !asset.isEmpty()) return null;
            if (type == ReceiptType.ASSET_DEPOSIT) return null;
            throw new BusinessException("Account " + account.getAccountNo() + " has no running loan.");
        }
        if (type == ReceiptType.ASSET_DEPOSIT) return null;
        throw new BusinessException("Account " + account.getAccountNo() + " has " + eligible.size() + " projects: fill Asset Type to say which.");
    }

    private void fillMissingAssetDetails(Project p, ProjectRequest asset) {
        if (p.isLoanStarted()) return;
        boolean changed = false;
        if (p.getAssetType() == null && asset.getAssetType() != null) {
            p.setAssetType(asset.getAssetType());
            changed = true;
        }
        if (p.getAssetDescription() == null && asset.getAssetDescription() != null) {
            p.setAssetDescription(asset.getAssetDescription());
            changed = true;
        }
        if (p.getQuotationCost() == null && asset.getQuotationCost() != null) {
            p.setQuotationCost(asset.getQuotationCost());
            changed = true;
        }
        if (p.getTargetDate() == null && asset.getTargetDate() != null) {
            p.setTargetDate(asset.getTargetDate());
            changed = true;
        }
        if (changed) projects.save(p);
    }

    private RowResult expenseRow(Branch branch, Row row, Map<String, Integer> c) {
        int n = row.getRowNum() + 1;
        LocalDate date = date(row, c.get("date"));
        BigDecimal amount = exactAmount(row, c.get("amount"));
        String voucher = text(row, c.get("voucher no"));
        if (date == null) throw new BusinessException("Date is missing or not a date.");
        if (amount == null || amount.signum() <= 0) throw new BusinessException("Payment amount must be greater than zero. Record confirmed zero expenditure on Daily return, not as a payment line.");
        if (voucher == null) throw new BusinessException("Voucher No is required.");
        String currency = text(row, c.get("currency"));
        if (c.containsKey("currency") && currency == null)
            throw new BusinessException("Confirm Currency on this payment row. Use USD only after checking the source; foreign-currency amounts require verified conversion before posting.");
        if (currency != null && !currency.equalsIgnoreCase("USD") && !currency.equalsIgnoreCase("US$"))
            throw new BusinessException("Expenditure must be in USD. Confirm the currency and conversion before importing; no exchange rate was guessed.");
        String rawKind = text(row, c.get("payment kind"));
        if (c.containsKey("payment kind") && rawKind == null)
            throw new BusinessException("Choose Payment Kind: OPERATING for a confirmed expense, or REVIEW for an unclear payment.");
        String kind = Optional.ofNullable(rawKind).orElse("OPERATING").toUpperCase(Locale.ROOT);
        if (!kind.equals("OPERATING") && !kind.equals("REVIEW"))
            throw new BusinessException("Payment Kind must be OPERATING or REVIEW. Record approved project disbursements through the project workflow, not twice as expenditure.");
        String payee = text(row, c.get("payee")), description = text(row, c.get("description"));
        if (payee == null || description == null)
            throw new BusinessException("Fill Paid To/Payee and Description. For an unclear payment choose REVIEW and record the wording reported by the clerk.");
        String notes = text(row, c.get("notes"));
        if (description.length() > 255 || payee.length() > 255 || voucher.length() > 255 || notes != null && notes.length() > 1000)
            throw new BusinessException("Keep payee, description and reference within 255 characters, and notes within 1000.");
        branches.lockForReturn(branch.getId()).orElseThrow();
        List<Expense> captured = expenses.findByBranchIdAndVoucherNoIgnoreCase(branch.getId(), voucher);
        if (!captured.isEmpty()) {
            Expense saved = captured.get(0);
            if (captured.size() != 1 || !saved.getExpenseDate().equals(date) || saved.getAmount().compareTo(amount) != 0
                    || !sameText(saved.getPayee(), payee) || !sameText(saved.getDescription(), description))
                throw new BusinessException("Reference " + voucher + " is already captured with different date, amount, recipient or purpose. Review the original payment; do not renumber it to post twice.");
            return new RowResult("Expenditure", n, Outcome.SKIPPED, "Reference " + voucher + " already captured; it was not counted twice.");
        }
        Expense e = new Expense();
        e.setBranch(branch);
        e.setExpenseDate(date);
        e.setVoucherNo(voucher);
        e.setCategory(Optional.ofNullable(text(row, c.get("category"))).orElse("Other"));
        e.setDescription(description);
        e.setPayee(payee);
        e.setAmount(amount);
        e.setCapturedBy(text(row, c.get("clerk")));
        e.setSource("IMPORT");
        e.setReviewRequired(kind.equals("REVIEW"));
        e.setReportDate(Optional.ofNullable(date(row, c.get("report date"))).orElse(date));
        e.setReviewNotes(notes);
        expenses.save(e);
        return new RowResult("Expenditure", n, Outcome.POSTED, e.isReviewRequired()
                ? "Payment $" + amount + " saved for classification review; not counted as operating expenditure."
                : e.getCategory() + " $" + amount + " posted on payment date " + date + ".");
    }

    private static boolean sameText(String a, String b) {
        return a == null ? b == null : b != null && normal(a).equals(normal(b));
    }

    private RowResult dailyRow(Branch branch, Row row, Map<String, Integer> c) {
        LocalDate date = date(row, c.get("date"));
        var saved = dailyReturns.record(branch.getId(), date, date(row, c.get("source date")),
                integer(row, c.get("physical inquiries")), integer(row, c.get("phone inquiries")),
                exactAmount(row, c.get("reported collections")), exactAmount(row, c.get("reported expenditure")),
                text(row, c.get("clerk")), text(row, c.get("notes")));
        return new RowResult("Daily return", row.getRowNum() + 1, saved.created() ? Outcome.POSTED : Outcome.SKIPPED,
                saved.created() ? "Daily declaration saved. Totals are controls only; no receipts or payments were created. Check return coverage for differences."
                        : "Identical daily declaration already captured.", false, null, branch.getName(), date.toString());
    }

    private Integer integer(Row row, Integer col) {
        BigDecimal value = exactAmount(row, col);
        if (value == null) return null;
        try { return value.intValueExact(); }
        catch (ArithmeticException e) { throw new BusinessException("Inquiry counts must be whole numbers."); }
    }

    private BigDecimal exactAmount(Row row, Integer col) {
        if (col == null || row.getCell(col) == null) return null;
        Cell cell = row.getCell(col);
        BigDecimal value = cell.getCellType() == CellType.NUMERIC || cell.getCellType() == CellType.FORMULA
                && cell.getCachedFormulaResultType() == CellType.NUMERIC ? BigDecimal.valueOf(cell.getNumericCellValue()) : amount(row, col);
        if (value != null && (value.stripTrailingZeros().scale() > 2 || value.precision() - value.scale() > 12))
            throw new BusinessException("Use amounts with no more than two decimal places and at most twelve digits before the decimal point.");
        return value;
    }

    // ---------------------------------------------------------------- cell reading

    private static Sheet namedSheet(Workbook wb, String name) {
        for (Sheet s : wb) if (s.getSheetName().trim().equalsIgnoreCase(name)) return s;
        return null;
    }

    private static String normal(String s) { return s.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT); }

    private static AssetType inferredAsset(String text) {
        if (text == null) return null;
        AssetType type = AssetType.parse(text);
        return type == AssetType.OTHER ? null : type;
    }

    private static ReceiptType returnType(String text) {
        ReceiptType type = ReceiptType.parse(text);
        return type != null ? type : inferredAsset(text) != null ? ReceiptType.ASSET_DEPOSIT : null;
    }

    private Long wholeId(Row row, Integer column) {
        String value = text(row, column);
        if (value == null) return null;
        try { long id = new BigDecimal(value).longValueExact(); if (id > 0) return id; }
        catch (NumberFormatException | ArithmeticException ignored) { }
        throw new BusinessException("Project ID must be a positive whole number.");
    }

    private static boolean hasReceiptHeaders(Map<String, Integer> columns) {
        return columns.keySet().containsAll(List.of("date", "receipt no", "type", "amount"));
    }

    private static String columnName(String name) {
        return switch (name.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "")) {
            case "date", "receiptdate", "paymentdate" -> "date";
            case "receiptno", "receiptnumber", "rno", "physicalreceiptno" -> "receipt no";
            case "type", "for", "purpose", "paymenttype", "receipttype" -> "type";
            case "amount", "amountusd", "amountpaid", "amountreceived" -> "amount";
            case "accountno", "accountnumber", "accno", "accnumber" -> "account no";
            case "name", "client", "clientname", "fullname", "payer" -> "full name";
            case "firstname", "fisrtname", "givennames" -> "first name";
            case "surname", "lastname" -> "surname";
            case "phone", "contact", "contactnumber", "phonenumber" -> "phone";
            case "clerk", "afcname", "clerkname" -> "clerk";
            case "districtlocation" -> "district / location";
            case "nationalid", "idnumber", "idno" -> "national id";
            case "project", "projecttype", "assettype" -> "asset type";
            case "projectdescription", "assetdescription" -> "asset description";
            case "projectid" -> "project id";
            case "voucherno", "vouchernumber" -> "voucher no";
            case "referenceno", "paymentreference" -> "voucher no";
            case "paidto", "recipient", "payee" -> "payee";
            case "paymentkind", "classification" -> "payment kind";
            case "reportdate" -> "report date";
            case "sourcedate" -> "source date";
            case "physicalinquiries", "physicalenquiries" -> "physical inquiries";
            case "phoneinquiries", "phoneenquiries" -> "phone inquiries";
            case "reportedcollections" -> "reported collections";
            case "reportedexpenditure", "reportedpayments" -> "reported expenditure";
            default -> name.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        };
    }

    private Map<String, Integer> headerColumns(Row header) {
        Map<String, Integer> columns = new HashMap<>();
        if (header != null) for (Cell cell : header) {
            String name = formatter.formatCellValue(cell);
            if (!name.isBlank()) columns.put(columnName(name), cell.getColumnIndex());
        }
        return columns;
    }

    private int headerRow(Sheet sheet) {
        for (int i = 0; i <= Math.min(sheet.getLastRowNum(), 20); i++) {
            Map<String, Integer> names = headerColumns(sheet.getRow(i));
            if (names.containsKey("date") && names.containsKey("amount")
                    && (names.containsKey("receipt no") || names.containsKey("voucher no"))) return i;
        }
        return 0;
    }

    private Map<String, Integer> columns(Sheet s) {
        return headerColumns(s.getRow(headerRow(s)));
    }

    private List<Row> dataRows(Sheet s) {
        List<Row> rows = new ArrayList<>();
        int header = headerRow(s);
        for (Row r : s) {
            if (r.getRowNum() <= header) continue;
            boolean any = false;
            for (Cell cell : r) {
                if ("Check".equalsIgnoreCase(text(s.getRow(header), cell.getColumnIndex()))) continue;
                if (text(r, cell.getColumnIndex()) != null) {
                    any = true;
                    break;
                }
            }
            if (any) rows.add(r);
        }
        return rows;
    }

    private static int typeOrder(String type) {
        ReceiptType t = returnType(type);
        return t == null ? 99 : t.ordinal();
    }

    private String text(Row r, Integer col) {
        if (col == null) return null;
        Cell c = r.getCell(col);
        if (c == null) return null;
        String s;
        if (c.getCellType() == CellType.FORMULA && c.getCachedFormulaResultType() == CellType.STRING)
            s = c.getStringCellValue().trim();
        else if (c.getCellType() == CellType.FORMULA && c.getCachedFormulaResultType() == CellType.NUMERIC)
            s = formatter.formatRawCellContents(c.getNumericCellValue(), c.getCellStyle().getDataFormat(), c.getCellStyle().getDataFormatString()).trim();
        else s = formatter.formatCellValue(c).trim();
        return s.isEmpty() ? null : s;
    }

    private BigDecimal amount(Row r, Integer col) {
        if (col == null) return null;
        Cell c = r.getCell(col);
        if (c == null) return null;
        if (c.getCellType() == CellType.NUMERIC || (c.getCellType() == CellType.FORMULA && c.getCachedFormulaResultType() == CellType.NUMERIC)) {
            return BigDecimal.valueOf(c.getNumericCellValue()).setScale(2, java.math.RoundingMode.HALF_UP);
        }
        String s = text(r, col);
        if (s == null) return null;
        try {
            return new BigDecimal(s.replaceAll("[$,\\s]", "").replace("USD", ""));
        } catch (NumberFormatException e) {
            throw new BusinessException("'" + s + "' is not an amount.");
        }
    }

    private LocalDate date(Row r, Integer col) {
        if (col == null) return null;
        Cell c = r.getCell(col);
        if (c == null) return null;
        if (c.getCellType() == CellType.NUMERIC || c.getCellType() == CellType.FORMULA && c.getCachedFormulaResultType() == CellType.NUMERIC)
            return DateUtil.getLocalDateTime(c.getNumericCellValue()).toLocalDate();
        String s = text(r, col);
        if (s == null) return null;
        for (DateTimeFormatter f : DATE_FORMATS) {
            try {
                return LocalDate.parse(s, f);
            } catch (DateTimeParseException ignored) {
                // try the next format
            }
        }
        throw new BusinessException("'" + s + "' is not a date (use dd/mm/yyyy).");
    }

    private LocalDate safeDate(Row r, Integer col) {
        try {
            return date(r, col);
        } catch (BusinessException e) {
            return null;
        }
    }

    private static String upper(String s) {
        return s == null ? null : s.toUpperCase();
    }
}
