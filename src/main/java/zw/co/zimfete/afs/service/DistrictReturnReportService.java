package zw.co.zimfete.afs.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import zw.co.zimfete.afs.domain.*;
import zw.co.zimfete.afs.repo.*;

/** Declared totals are compared with the ledger, never added to it. */
@Service
@Transactional(readOnly = true)
public class DistrictReturnReportService {
    private final BranchRepository branches;
    private final DistrictDailyReturnRepository returns;
    private final ExpenseRepository expenses;
    private final ReportService reports;
    public DistrictReturnReportService(BranchRepository branches, DistrictDailyReturnRepository returns,
                                      ExpenseRepository expenses, ReportService reports) {
        this.branches = branches; this.returns = returns; this.expenses = expenses; this.reports = reports;
    }
    public record Row(LocalDate date, Branch branch, DistrictDailyReturn declaration,
                      BigDecimal capturedCollections, BigDecimal paidOperating, BigDecimal reportedPaymentLines,
                      BigDecimal reviewPayments, String status, String followup) { }
    public record BranchSummary(Branch branch, long expected, long received, long missing, long attention,
                                Long physical, Long phone, BigDecimal declaredCollections, BigDecimal declaredPayments) { }
    public record Coverage(LocalDate from, LocalDate to, List<Row> rows, List<BranchSummary> branches,
                           long expected, long received, long attention, long physical, long phone,
                           BigDecimal declaredCollections, BigDecimal declaredPayments) {
        public long getMissing() { return expected - received; }
        public BigDecimal getPercent() { return expected == 0 ? BigDecimal.ZERO : BigDecimal.valueOf(received * 100).divide(BigDecimal.valueOf(expected), 2, RoundingMode.HALF_UP); }
    }

    public Coverage coverage(LocalDate from, LocalDate to, Long branchId) {
        List<Branch> roster = branches.findAllByOrderByHeadOfficeDescNameAsc().stream()
                .filter(Branch::isOperating).filter(b -> branchId == null || b.getId().equals(branchId)).toList();
        Map<String, DistrictDailyReturn> declared = returns.findByReportDateBetweenOrderByReportDateAsc(from, to).stream()
                .collect(Collectors.toMap(r -> key(r.getBranch(), r.getReportDate()), Function.identity()));
        var cash = reports.cashReport(from, to, branchId);
        Map<String, BigDecimal> inflow = new HashMap<>(), paid = new HashMap<>(), lines = new HashMap<>(), pending = new HashMap<>();
        cash.receipts().forEach(r -> add(inflow, key(r.getBranch(), r.getReceiptDate()), r.getAmount()));
        cash.expenses().forEach(e -> add(paid, key(e.getBranch(), e.getExpenseDate()), e.getAmount()));
        // Include delayed payments according to the day they were reported, even if paid outside this period.
        Map<Long, Expense> paymentRows = new HashMap<>();
        expenses.find(from, to, branchId).forEach(e -> paymentRows.put(e.getId(), e));
        expenses.findByReportDateBetweenOrderByReportDateAsc(from, to).stream()
                .filter(e -> branchId == null || e.getBranch().getId().equals(branchId)).forEach(e -> paymentRows.put(e.getId(), e));
        for (Expense e : paymentRows.values()) {
            String k = key(e.getBranch(), e.getReportDate() == null ? e.getExpenseDate() : e.getReportDate());
            add(lines, k, e.getAmount());
            if (e.isReviewRequired()) add(pending, k, e.getAmount());
        }
        cash.disbursements().forEach(p -> add(lines, key(p.getBranch(), p.getProjectStartDate()), p.getDisbursedAmount()));
        cash.savingsWithdrawals().forEach(e -> add(lines, key(e.getBranch(), e.getDate()), e.getAmount()));
        List<Row> rows = new ArrayList<>();
        LocalDate through = to.isAfter(LocalDate.now()) ? LocalDate.now() : to;
        for (LocalDate date = from; !date.isAfter(through); date = date.plusDays(1)) for (Branch branch : roster) {
            String k = key(branch, date); var declaration = declared.get(k);
            BigDecimal rec = inflow.getOrDefault(k, BigDecimal.ZERO), cost = paid.getOrDefault(k, BigDecimal.ZERO);
            BigDecimal reportedLines = lines.getOrDefault(k, BigDecimal.ZERO), review = pending.getOrDefault(k, BigDecimal.ZERO);
            List<String> followup = new ArrayList<>();
            if (declaration == null) followup.add("Obtain the daily return. No submission is not a confirmed zero, even if transactions have been captured.");
            else {
                if (declaration.getReportedCollections() == null) followup.add("Collections total not reported.");
                else if (declaration.getReportedCollections().compareTo(rec) != 0) followup.add("Reported collections differ from captured receipts by $" + ReportService.money(declaration.getReportedCollections().subtract(rec)) + ".");
                if (declaration.getReportedExpenditure() == null) followup.add("Expenditure not reported; do not assume zero.");
                else if (declaration.getReportedExpenditure().compareTo(reportedLines) != 0) followup.add("Reported payments differ from itemised payment lines by $" + ReportService.money(declaration.getReportedExpenditure().subtract(reportedLines)) + ".");
                if (declaration.getPhysicalInquiries() == null || declaration.getPhoneInquiries() == null) followup.add("One or both inquiry counts are unknown.");
                if (declaration.getReportedCollections() != null && declaration.getReportedExpenditure() != null
                        && declaration.getReportedExpenditure().compareTo(declaration.getReportedCollections()) > 0)
                    followup.add("Reported payments exceed collections by $" + ReportService.money(declaration.getReportedExpenditure().subtract(declaration.getReportedCollections()))
                            + ". Reconcile opening cash, banking and transfers; this is not proof of a negative closing cash balance.");
            }
            if (review.signum() > 0) followup.add("Clarify recipient, purpose and classification of $" + ReportService.money(review) + " in payments awaiting review.");
            final LocalDate day = date;
            if (paymentRows.values().stream().anyMatch(e -> e.getBranch().getId().equals(branch.getId()) && day.equals(e.getReportDate()) && !day.equals(e.getExpenseDate())))
                followup.add("Includes delayed payment reporting. Cash reports use the original payment date; check the itemised lines and references.");
            rows.add(new Row(date, branch, declaration, rec, cost, reportedLines, review,
                    declaration == null ? "Missing" : followup.isEmpty() ? "Received" : "Received — needs attention", String.join(" ", followup)));
        }
        List<BranchSummary> summaries = new ArrayList<>();
        for (Branch branch : roster) {
            var own = rows.stream().filter(r -> r.branch().getId().equals(branch.getId())).toList();
            long received = own.stream().filter(r -> r.declaration() != null).count();
            summaries.add(new BranchSummary(branch, own.size(), received, own.size() - received,
                    own.stream().filter(r -> r.declaration() != null && !r.followup().isBlank()).count(),
                    inquirySum(own, DistrictDailyReturn::getPhysicalInquiries), inquirySum(own, DistrictDailyReturn::getPhoneInquiries),
                    declaredSum(own, DistrictDailyReturn::getReportedCollections), declaredSum(own, DistrictDailyReturn::getReportedExpenditure)));
        }
        return new Coverage(from, to, rows, summaries, rows.size(), rows.stream().filter(r -> r.declaration() != null).count(),
                rows.stream().filter(r -> r.declaration() != null && !r.followup().isBlank()).count(),
                summaries.stream().map(BranchSummary::physical).filter(Objects::nonNull).mapToLong(Long::longValue).sum(),
                summaries.stream().map(BranchSummary::phone).filter(Objects::nonNull).mapToLong(Long::longValue).sum(),
                declaredSum(rows, DistrictDailyReturn::getReportedCollections), declaredSum(rows, DistrictDailyReturn::getReportedExpenditure));
    }
    private static Long inquirySum(List<Row> rows, Function<DistrictDailyReturn, Integer> field) {
        var known = rows.stream().filter(r -> r.declaration() != null).map(r -> field.apply(r.declaration())).filter(Objects::nonNull).toList();
        return known.isEmpty() ? null : known.stream().mapToLong(Integer::longValue).sum();
    }
    private static BigDecimal declaredSum(List<Row> rows, Function<DistrictDailyReturn, BigDecimal> field) {
        var known = rows.stream().filter(r -> r.declaration() != null).map(r -> field.apply(r.declaration())).filter(Objects::nonNull).toList();
        return known.isEmpty() ? null : ReportService.sum(known.stream());
    }
    private static String key(Branch branch, LocalDate date) { return branch.getId() + ":" + date; }
    private static void add(Map<String, BigDecimal> map, String key, BigDecimal amount) { if (amount != null) map.merge(key, amount, BigDecimal::add); }

    public String whatsapp(Coverage c) {
        StringBuilder text = new StringBuilder("\n*RETURN COVERAGE*\n");
        text.append(c.received()).append(" / ").append(c.expected()).append(" expected branch-day returns received (").append(c.getPercent()).append("%).\n");
        text.append("Inquiries reported: physical ").append(c.physical()).append(", phone ").append(c.phone()).append(". Unknown counts and missing returns are excluded, not confirmed as zero.\n");
        text.append("Reported collections: ").append(c.declaredCollections() == null ? "not reported" : "$" + ReportService.money(c.declaredCollections())).append("; reported payments: ")
                .append(c.declaredPayments() == null ? "not reported" : "$" + ReportService.money(c.declaredPayments())).append(". These are control totals, not extra cash entries.\n");
        c.branches().stream().filter(b -> b.missing() > 0).forEach(b -> text.append("Missing: ").append(b.branch().getName()).append(" — ").append(b.missing()).append(" day(s).\n"));
        c.rows().stream().filter(r -> r.declaration() != null && !r.followup().isBlank()).limit(25)
                .forEach(r -> text.append(r.branch().getName()).append(" ").append(r.date()).append(": ").append(r.followup()).append("\n"));
        text.append("Coverage uses configured operating branches and calendar days through today. Check the detailed report for all follow-up items.\n");
        return text.toString();
    }
}
