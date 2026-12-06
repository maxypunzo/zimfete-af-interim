package zw.co.zimfete.afs.service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import zw.co.zimfete.afs.domain.*;
import zw.co.zimfete.afs.repo.*;

@Service
@Transactional(readOnly = true)
public class ActivityReportService {
    public enum Activity {
        LOAN_REPAYMENT("Loan repayments"), ACCOUNTS_OPENED("Asset finance accounts opened"), SAVINGS_OPENED("Savings accounts opened"),
        ASSET_DEPOSIT("Asset finance deposits"), ACCOUNT_OPENING("Account opening fee payments"),
        JOINING_FEE("Joining fees"), SUBSCRIPTION("Subscriptions"), OTHER_INCOME("Other income"),
        SAVINGS_DEPOSIT("Savings deposits"), SAVINGS_WITHDRAWAL("Savings withdrawals");
        private final String label;
        Activity(String label) { this.label = label; }
        public String getLabel() { return label; }
    }
    public record Row(LocalDate date, String branch, String client, String account, String reference,
                      String project, String method, BigDecimal amount, String status) {}
    public record Report(Activity activity, LocalDate from, LocalDate to, String branch,
                         List<Row> rows, BigDecimal total) {
        public boolean isAccounts() { return activity == Activity.ACCOUNTS_OPENED || activity == Activity.SAVINGS_OPENED; }
    }
    private final ReceiptRepository receipts;
    private final AssetAccountRepository accounts;
    private final BranchRepository branches;
    private final SavingsEntryRepository savings;
    private final SavingsAccountRepository savingsAccounts;
    public ActivityReportService(ReceiptRepository receipts, AssetAccountRepository accounts, BranchRepository branches, SavingsEntryRepository savings, SavingsAccountRepository savingsAccounts) {
        this.receipts = receipts; this.accounts = accounts; this.branches = branches;
        this.savings = savings;
        this.savingsAccounts = savingsAccounts;
    }
    public Report report(Activity activity, LocalDate from, LocalDate to, Long branchId) {
        if (from.isAfter(to)) throw new IllegalArgumentException("From date must be on or before To date.");
        String branch = branchId == null ? "All branches" : branches.findById(branchId)
                .orElseThrow(() -> new IllegalArgumentException("Choose an existing branch.")).getLabel();
        List<Row> rows;
        if (activity == Activity.SAVINGS_OPENED) {
            rows = savingsAccounts.findAll().stream().filter(a -> !a.getOpenedDate().isBefore(from) && !a.getOpenedDate().isAfter(to))
                    .filter(a -> branchId==null || a.getBranch().getId().equals(branchId))
                    .sorted(Comparator.comparing(SavingsAccount::getOpenedDate).reversed())
                    .map(a -> new Row(a.getOpenedDate(),a.getBranch().getLabel(),a.getClient().getFullName(),
                        a.getNumber(),"","","",null,a.isClosed() ? "Closed" : "Open")).toList();
        } else if (activity == Activity.ACCOUNTS_OPENED) {
            rows = accounts.findOpened(from, to, branchId).stream()
                    .map(a -> new Row(a.getOpenedDate(), a.getBranch().getLabel(), a.getClient().getFullName(),
                            a.getNumberLabel(), "", "", "", null, a.getStatusLabel())).toList();
        } else if (activity == Activity.SAVINGS_WITHDRAWAL) {
            rows = savings.findByDateBetweenOrderByDateAscIdAsc(from,to).stream()
                    .filter(e -> !e.isReversed() && e.getKind()==SavingsEntry.Kind.WITHDRAWAL && (branchId==null || e.getBranch().getId().equals(branchId)))
                    .map(e -> new Row(e.getDate(),e.getBranch().getLabel(),e.getAccount().getClient().getFullName(),
                        e.getAccount().getNumber(),e.getReference(),"Savings","Paid",e.getAmount(),"")).toList();
        } else {
            rows = receipts.find(from, to, branchId, ReceiptType.valueOf(activity.name())).stream()
                    .filter(r -> !r.isReversed() && r.isCash())
                    .map(r -> new Row(r.getReceiptDate(), r.getBranch().getLabel(), r.getPayerName(),
                            r.getSavingsAccount()!=null ? r.getSavingsAccount().getNumber() : r.getAccount() == null ? "" : r.getAccount().getNumberLabel(), r.getReceiptNo(),
                            r.getProject() == null ? "" : r.getProject().getAssetLabel(), r.getPaymentMethod(),
                            r.getAmount(), "")).toList();
        }
        return new Report(activity, from, to, branch, rows,
                rows.stream().map(Row::amount).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add));
    }
    public byte[] excel(Report report) throws IOException {
        try (var book = new XSSFWorkbook(); var out = new ByteArrayOutputStream()) {
            var sheet = book.createSheet("Activity report");
            sheet.createRow(0).createCell(0).setCellValue(report.activity().getLabel());
            sheet.createRow(1).createCell(0).setCellValue(report.from() + " to " + report.to() + " | " + report.branch());
            sheet.createRow(2).createCell(0).setCellValue(report.isAccounts()
                    ? "Accounts selected by opened date; status is current. No payment total is implied."
                    : "Payments selected by receipt date and collecting branch. Reversals and balances brought forward excluded. Split receipts show only this activity's allocation.");
            String[] headings = report.isAccounts() ? new String[]{"Opened date", "Branch", "Client", "Account", "Current status"}
                    : new String[]{"Receipt date", "Collecting branch", "Payer", "Account", "Receipt number", "Project", "Payment method", "Amount USD"};
            var header = sheet.createRow(4);
            for (int c = 0; c < headings.length; c++) header.createCell(c).setCellValue(headings[c]);
            var money = book.createCellStyle(); money.setDataFormat(book.createDataFormat().getFormat("#,##0.00"));
            int n = 5;
            for (Row row : report.rows()) {
                var line = sheet.createRow(n++);
                String[] values = report.isAccounts()
                        ? new String[]{row.date().toString(), row.branch(), row.client(), row.account(), row.status()}
                        : new String[]{row.date().toString(), row.branch(), row.client(), row.account(), row.reference(), row.project(), row.method()};
                for (int c = 0; c < values.length; c++) line.createCell(c).setCellValue(values[c]);
                if (!report.isAccounts()) { var cell = line.createCell(7); cell.setCellValue(row.amount().doubleValue()); cell.setCellStyle(money); }
            }
            var total = sheet.createRow(n);
            total.createCell(0).setCellValue("Records: " + report.rows().size());
            if (!report.isAccounts()) { var cell = total.createCell(7); cell.setCellValue(report.total().doubleValue()); cell.setCellStyle(money); }
            sheet.createFreezePane(0, 5);
            sheet.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(4, Math.max(4, n - 1), 0, headings.length - 1));
            for (int c = 0; c < headings.length; c++) { sheet.autoSizeColumn(c); sheet.setColumnWidth(c, Math.min(14000, sheet.getColumnWidth(c) + 512)); }
            book.write(out); return out.toByteArray();
        }
    }
}
