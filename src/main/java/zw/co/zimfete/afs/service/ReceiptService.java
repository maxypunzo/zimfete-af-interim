package zw.co.zimfete.afs.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import zw.co.zimfete.afs.domain.*;
import zw.co.zimfete.afs.repo.*;

/**
 * Records receipts and keeps the registers in step: one receipt updates the client's membership fees, the
 * account's opening fee, the project's deposits or loan, and the reports (which read the receipts table).
 */
@Service
public class ReceiptService {
    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager entityManager;
    private final ReceiptRepository receipts;
    private final ReceiptPaymentRepository payments;
    private final ClientRepository clients;
    private final AssetAccountRepository accounts;
    private final ProjectRepository projects;
    private final BranchRepository branches;
    private final NumberService numbers;
    private final StatusService status;

    public ReceiptService(ReceiptRepository receipts, ClientRepository clients, AssetAccountRepository accounts,
                          ProjectRepository projects, BranchRepository branches, NumberService numbers, StatusService status,
                          ReceiptPaymentRepository payments) {
        this.payments = payments;
        this.receipts = receipts;
        this.clients = clients;
        this.accounts = accounts;
        this.projects = projects;
        this.branches = branches;
        this.numbers = numbers;
        this.status = status;
    }

    @Transactional
    public Receipt record(ReceiptRequest req) {
        if (req.getType() == ReceiptType.SAVINGS_DEPOSIT)
            throw new BusinessException("Record savings deposits from the Savings account page.");
        if (req.hasMembershipSplit()) return recordMembershipSplit(req);
        if (req.getOpeningAllocation() != null || req.getDepositAllocation() != null) return recordSplit(req);
        return recordAllocation(req, null);
    }

    /** Known district cash, with beneficiary/account verified but project not yet identified. */
    @Transactional
    public Receipt recordImportedDepositPending(ReceiptRequest req) {
        if (req.getType() != ReceiptType.ASSET_DEPOSIT || !Receipt.SOURCE_IMPORT.equals(req.getSource())
                || req.getAccountId() == null || req.getProjectId() != null
                || req.getOpeningAllocation() != null || req.getDepositAllocation() != null || req.hasMembershipSplit())
            throw new BusinessException("Only an imported account deposit may wait for project allocation.");
        return recordAllocation(req, null, true);
    }

    private Receipt recordMembershipSplit(ReceiptRequest req) {
        if (req.getOpeningAllocation() != null || req.getDepositAllocation() != null)
            throw new BusinessException("Use only one split payment section per receipt.");
        if (req.getType() != ReceiptType.JOINING_FEE)
            throw new BusinessException("Choose Joining fee under For for a joining fee and subscription split.");
        BigDecimal joining = req.getJoiningAllocation();
        BigDecimal subscription = req.getSubscriptionAllocation();
        if (joining == null || subscription == null || joining.signum() <= 0 || subscription.signum() <= 0)
            throw new BusinessException("Enter positive joining-fee and subscription allocations.");
        if (req.getAmount() == null || joining.add(subscription).compareTo(req.getAmount()) != 0)
            throw new BusinessException("Allocations must equal the total payment amount.");
        if (req.getReceiptNo() == null || req.getReceiptNo().isBlank())
            throw new BusinessException("Enter the physical receipt number for this split payment.");

        ReceiptRequest firstLine = copyPayment(req);
        firstLine.setType(ReceiptType.JOINING_FEE);
        firstLine.setClientId(req.getClientId());
        firstLine.setAccountId(req.getAccountId());
        firstLine.setProjectId(req.getProjectId());
        firstLine.setAmount(joining);
        Receipt first = recordAllocation(firstLine, null);

        ReceiptRequest secondLine = copyPayment(req);
        secondLine.setType(ReceiptType.SUBSCRIPTION);
        secondLine.setClientId(first.getClient().getId());
        secondLine.setBranchId(first.getBranch().getId());
        secondLine.setReceiptDate(first.getReceiptDate());
        secondLine.setAmount(subscription);
        secondLine.setMonths(req.getMonths());
        first.getPayment().setTotal(req.getAmount());
        recordAllocation(secondLine, first.getPayment());
        return first;
    }

    private Receipt recordSplit(ReceiptRequest req) {
        BigDecimal opening = req.getOpeningAllocation();
        BigDecimal deposit = req.getDepositAllocation();
        if (opening == null || deposit == null || opening.signum() <= 0 || deposit.signum() <= 0)
            throw new BusinessException("Enter positive opening-fee and deposit allocations, or clear both split fields.");
        if (req.getAmount() == null || opening.add(deposit).compareTo(req.getAmount()) != 0)
            throw new BusinessException("Allocations must equal the total payment amount.");
        if (req.getAccountId() == null || req.getProjectId() == null)
            throw new BusinessException("Choose the existing account and the project for this split payment.");
        Project project = projects.findById(req.getProjectId()).orElseThrow(() -> new BusinessException("Project not found."));
        if (!project.getAccount().getId().equals(req.getAccountId()))
            throw new BusinessException("The selected project does not belong to the selected account.");
        if (req.getReceiptNo() == null || req.getReceiptNo().isBlank())
            throw new BusinessException("Enter the physical receipt number for this deposit.");
        ReceiptRequest fee = copyPayment(req);
        fee.setType(ReceiptType.ACCOUNT_OPENING);
        fee.setAccountId(req.getAccountId());
        fee.setClientId(req.getClientId());
        fee.setAmount(opening);
        Receipt first = recordAllocation(fee, null);
        ReceiptRequest asset = copyPayment(req);
        asset.setType(ReceiptType.ASSET_DEPOSIT);
        asset.setAccountId(req.getAccountId());
        asset.setProjectId(req.getProjectId());
        asset.setClientId(req.getClientId());
        asset.setAmount(deposit);
        // Header total is fixed before the second allocation is attached, within this transaction.
        first.getPayment().setTotal(req.getAmount());
        recordAllocation(asset, first.getPayment());
        return first;
    }

    private ReceiptRequest copyPayment(ReceiptRequest req) {
        ReceiptRequest copy = new ReceiptRequest();
        copy.setBranchId(req.getBranchId());
        copy.setReceiptDate(req.getReceiptDate());
        copy.setReceiptNo(req.getReceiptNo());
        copy.setPaymentMethod(req.getPaymentMethod());
        copy.setReference(req.getReference());
        copy.setCapturedBy(req.getCapturedBy());
        copy.setDescription(req.getDescription());
        copy.setSource(req.getSource());
        return copy;
    }

    private Receipt recordAllocation(ReceiptRequest req, ReceiptPayment payment) {
        return recordAllocation(req, payment, false);
    }

    private Receipt recordAllocation(ReceiptRequest req, ReceiptPayment payment, boolean pending) {
        ReceiptType type = req.getType();
        if (type == null) throw new BusinessException("Choose what the receipt is for.");
        if (req.getAmount() == null || req.getAmount().signum() <= 0) throw new BusinessException("Amount must be greater than zero.");
        try { req.getAmount().setScale(2, RoundingMode.UNNECESSARY); }
        catch (ArithmeticException e) { throw new BusinessException("Amounts must use at most two decimal places."); }
        if (req.getReceiptDate() == null) req.setReceiptDate(LocalDate.now());
        if (req.getReceiptDate().isAfter(LocalDate.now())) throw new BusinessException("Receipt date cannot be in the future.");

        Project project = req.getProjectId() == null ? null
                : projects.findById(req.getProjectId()).orElseThrow(() -> new BusinessException("Project not found."));
        AssetAccount account = project != null ? project.getAccount() : req.getAccountId() == null ? null
                : accounts.findById(req.getAccountId()).orElseThrow(() -> new BusinessException("Account not found."));
        if (account != null) {
            account = accounts.findForPayment(account.getId()).orElseThrow(() -> new BusinessException("Account not found."));
            status.recalcAccount(account);
        }
        Client client = account != null ? account.getClient() : req.getClientId() == null ? null
                : clients.findById(req.getClientId()).orElseThrow(() -> new BusinessException("Client not found."));
        if (project != null && req.getAccountId() != null && !project.getAccount().getId().equals(req.getAccountId()))
            throw new BusinessException("The selected project does not belong to the selected account.");
        if (client != null && req.getClientId() != null && !client.getId().equals(req.getClientId()))
            throw new BusinessException("The selected account or project belongs to a different client.");

        if (!pending && type.needsProject() && project == null && account != null) project = onlyProject(account, type);
        if (!pending && type.needsProject() && project == null) {
            throw new BusinessException(type.getLabel() + " must be posted to a project on an asset finance account.");
        }
        if (type != ReceiptType.OTHER_INCOME && client == null) throw new BusinessException("Choose the client who paid.");

        switch (type) {
            case JOINING_FEE, SUBSCRIPTION -> {
                if (!client.isSaccoMember()) {
                    throw new BusinessException(client.getFullName() + " is not a SACCO member. Joining fees and subscriptions are for "
                            + "members from the veteran community: enrol them as a member first.");
                }
                if (type == ReceiptType.JOINING_FEE && client.isJoiningFeePaid()) {
                    throw new BusinessException(client.getFullName() + " has already paid the joining fee.");
                }
            }
            case ACCOUNT_OPENING -> {
                if (account == null) throw new BusinessException("Choose the account the opening fee is for, or open a new account from the client's page.");
                if (account.getOpeningFeeBalance().signum() == 0) throw new BusinessException("The opening fee for " + account.getAccountNo() + " is already fully paid.");
                if (req.getAmount().compareTo(account.getOpeningFeeBalance()) > 0) {
                    throw new BusinessException("Only $" + account.getOpeningFeeBalance() + " of the opening fee is outstanding on " + account.getAccountNo() + ".");
                }
            }
            case ASSET_DEPOSIT -> {
                if (project != null && !project.getStatus().isPreStart()) {
                    throw new BusinessException(project.getStatus() == ProjectStatus.CANCELLED ? "That project is cancelled."
                            : "The project " + project.getLabel() + " has started; payments now go in as loan repayments.");
                }
            }
            case LOAN_REPAYMENT -> {
                if (!project.isLoanStarted()) {
                    throw new BusinessException(project.getLabel() + " has no running loan yet. Post this as a deposit, or start the project first.");
                }
            }
            default -> { }
        }
        if (account != null && account.isClosed()) throw new BusinessException("Account " + account.getAccountNo() + " is closed.");

        Branch branch = req.getBranchId() != null ? branches.findById(req.getBranchId()).orElseThrow()
                : account != null ? account.getBranch() : client != null ? client.getBranch() : null;
        if (branch == null) throw new BusinessException("Choose a branch.");

        Integer months = req.getMonths();
        if (type == ReceiptType.SUBSCRIPTION && (months == null || months <= 0)) {
            months = Math.max(1, req.getAmount().divide(ReceiptType.SUBSCRIPTION.getStandardAmount(), 0, RoundingMode.DOWN).intValue());
        }

        String no = req.getReceiptNo() == null
                ? "" : req.getReceiptNo().trim();

        final Long branchId = branch.getId();

        if (no.isEmpty()) {
            if (type == ReceiptType.ASSET_DEPOSIT) {
                throw new BusinessException(
                        "Enter the physical receipt number for this deposit.");
            }

            no = numbers.receiptNo(branch,
                    n -> payments.existsByBranchIdAndNumberKey(branchId, n.trim().toUpperCase(java.util.Locale.ROOT)));
        } else if (payment == null) {
            // Also handles receipts cancelled before number reuse was supported.
            var reserved = payments.findForNumberReservation(branchId, no.toUpperCase(java.util.Locale.ROOT));
            if (reserved.isPresent()) {
                ReceiptPayment previous = reserved.get();
                if (previous.getSupersededBy() != null || previous.getAllocations().isEmpty()
                        || previous.getAllocations().stream().anyMatch(line -> !line.isReversed())) {
                    throw new BusinessException("Receipt number " + no + " already exists for " + branch.getName() + ".");
                }
                previous.releaseCancelledNumber();
                payments.flush();
            }
        }

        Receipt r = new Receipt();
        if (payment == null) {
            try {
                payment = payments.saveAndFlush(new ReceiptPayment(branch, no, req.getAmount()));
            } catch (org.springframework.dao.DataIntegrityViolationException e) {
                throw new BusinessException("Receipt number " + no + " already exists for " + branch.getName() + ".");
            }
        }
        r.setPayment(payment);
        payment.getAllocations().add(r);
        r.setReceiptNo(no);
        r.setReceiptDate(req.getReceiptDate());
        r.setBranch(branch);
        r.setClient(client);
        r.setAccount(account);
        r.setProject(type.needsProject() ? project : null);
        r.setType(type);
        r.setAmount(req.getAmount().setScale(2, RoundingMode.HALF_UP));
        r.setMonths(type == ReceiptType.SUBSCRIPTION ? months : null);
        r.setPaymentMethod(blankToNull(req.getPaymentMethod()));
        r.setReference(blankToNull(req.getReference()));
        r.setCapturedBy(blankToNull(req.getCapturedBy()));
        r.setDescription(blankToNull(req.getDescription()));
        r.setSource(req.getSource());
        receipts.saveAndFlush(r);

        applyEffects(r);
        return r;
    }

    /** Reverses a receipt captured in error. The row stays for audit but no longer counts anywhere. */
    @Transactional
    public Receipt reverse(Long receiptId, String reason) {
        Receipt r = receipts.findById(receiptId).orElseThrow(() -> new BusinessException("Receipt not found."));
        if (r.getAllocations().stream().anyMatch(line -> line.isTransferredToSavings() || line.getSavingsAccount() != null))
            throw new BusinessException("This receipt is linked to savings. Review the savings ledger before correcting it; it cannot be reversed here.");
        if (r.getAccount() != null) {
            accounts.findForPayment(r.getAccount().getId()).orElseThrow();
            receipts.flush();
            entityManager.refresh(r);
        }
        ReceiptLocks.lock(r,entityManager);
        if (r.getAccount()!=null) accounts.findForPayment(r.getAccount().getId()).orElseThrow();
        if (r.getAllocations().stream().anyMatch(line -> line.isTransferredToSavings() || line.getSavingsAccount()!=null))
            throw new BusinessException("This receipt is linked to savings and cannot be reversed here.");
        if (r.isReversed()) return r;
        for (Receipt line : r.getAllocations()) {
            line.setReversed(true);
            line.setDescription(((line.getDescription() == null ? "" : line.getDescription() + " | ") + "REVERSED: " + (reason == null ? "" : reason)).trim());
        }
        receipts.flush();
        r.getAllocations().forEach(this::applyEffects);
        return r;
    }

    private void applyEffects(Receipt r) {
        if (r.getClient() != null) status.recalcClient(r.getClient());
        if (r.getAccount() != null) status.recalcAccount(r.getAccount());
        if (r.getProject() != null) status.recalcProject(r.getProject());
    }

    /** When only the account is given, use its single eligible project. */
    private Project onlyProject(AssetAccount account, ReceiptType type) {
        List<Project> eligible = projects.findByAccountIdOrderByIdAsc(account.getId()).stream()
                .filter(p -> type == ReceiptType.LOAN_REPAYMENT ? p.isLoanStarted() : p.getStatus().isPreStart()).toList();
        if (eligible.size() == 1) return eligible.get(0);
        if (eligible.isEmpty()) {
            throw new BusinessException("Account " + account.getAccountNo() + " has no project "
                    + (type == ReceiptType.LOAN_REPAYMENT ? "with a running loan." : "taking deposits. Add the project (asset) first."));
        }
        throw new BusinessException("Account " + account.getAccountNo() + " has " + eligible.size() + " projects: choose which one.");
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    public static BigDecimal orZero(BigDecimal b) {
        return b == null ? BigDecimal.ZERO : b;
    }
}
