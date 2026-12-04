package zw.co.zimfete.afs.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import zw.co.zimfete.afs.domain.DistrictDailyReturn;
import zw.co.zimfete.afs.repo.*;

@Service
public class DistrictDailyReturnService {
    private final BranchRepository branches;
    private final DistrictDailyReturnRepository returns;
    public DistrictDailyReturnService(BranchRepository branches, DistrictDailyReturnRepository returns) {
        this.branches = branches; this.returns = returns;
    }
    public record Saved(DistrictDailyReturn declaration, boolean created) { }

    @Transactional
    public Saved record(Long branchId, LocalDate date, LocalDate sourceDate, Integer physical, Integer phone,
                        BigDecimal collections, BigDecimal expenditure, String clerk, String notes) {
        validate(date, sourceDate, physical, phone, collections, expenditure, notes);
        var branch = branches.lockForReturn(branchId).orElseThrow(() -> new BusinessException("Branch not found."));
        if (!branch.isOperating()) throw new BusinessException("Choose an operating branch for a daily return.");
        var existing = returns.findByBranchIdAndReportDate(branchId, date);
        if (existing.isPresent()) {
            var saved = existing.get();
            if (!Objects.equals(saved.getPhysicalInquiries(), physical) || !Objects.equals(saved.getPhoneInquiries(), phone)
                    || !sameMoney(saved.getReportedCollections(), collections) || !sameMoney(saved.getReportedExpenditure(), expenditure))
                throw new BusinessException("A daily return for this branch/date already exists with different totals or inquiries. Review it on the Daily return page before correcting it; it was not overwritten.");
            return new Saved(saved, false);
        }
        var row = new DistrictDailyReturn(); row.setBranch(branch); row.setReportDate(date);
        fill(row, date, sourceDate, physical, phone, collections, expenditure, clerk, notes);
        return new Saved(returns.save(row), true);
    }

    private static void validate(LocalDate date, LocalDate sourceDate, Integer physical, Integer phone,
                                 BigDecimal collections, BigDecimal expenditure, String notes) {
        if (date == null) throw new BusinessException("Report Date is required.");
        if (sourceDate != null && !sourceDate.equals(date))
            throw new BusinessException("Report Date and Source Date disagree. Confirm the date/year with the clerk; do not silently move a return to another date.");
        if (physical != null && physical < 0 || phone != null && phone < 0)
            throw new BusinessException("Inquiries must be zero or a positive whole number; leave unknown counts blank.");
        validateMoney(collections); validateMoney(expenditure);
        if (notes != null && notes.length() > 1000) throw new BusinessException("Keep return notes within 1000 characters.");
    }

    @Transactional
    public void correct(Long branchId, LocalDate date, LocalDate sourceDate, Integer physical, Integer phone,
                        BigDecimal collections, BigDecimal expenditure, String clerk, String notes, String reason, String actor) {
        validate(date, sourceDate, physical, phone, collections, expenditure, notes);
        if (reason == null || reason.isBlank()) throw new BusinessException("Record the reason and evidence for correcting this declaration.");
        branches.lockForReturn(branchId).orElseThrow();
        var row = returns.findByBranchIdAndReportDate(branchId, date).orElseThrow(() -> new BusinessException("No existing return on this branch/date. Save it as a new return."));
        String audit = (row.getCorrections() == null ? "" : row.getCorrections() + "\n") + LocalDate.now() + " by " + actor
                + ": previous collections=" + row.getReportedCollections() + ", payments=" + row.getReportedExpenditure()
                + ", physical=" + row.getPhysicalInquiries() + ", phone=" + row.getPhoneInquiries()
                + ", source date=" + row.getSourceDate() + ", notes=" + row.getNotes() + ". Reason: " + reason.trim();
        if (audit.length() > 4000) throw new BusinessException("Correction history exceeds 4000 characters; retain evidence and ask for review.");
        row.setCorrections(audit);
        fill(row, date, sourceDate, physical, phone, collections, expenditure, clerk, notes);
        returns.save(row);
    }

    private static void fill(DistrictDailyReturn row, LocalDate date, LocalDate sourceDate, Integer physical, Integer phone,
                             BigDecimal collections, BigDecimal expenditure, String clerk, String notes) {
        row.setSourceDate(sourceDate == null ? date : sourceDate); row.setPhysicalInquiries(physical); row.setPhoneInquiries(phone);
        row.setReportedCollections(collections); row.setReportedExpenditure(expenditure);
        row.setCapturedBy(clerk); row.setNotes(notes);
    }
    private static void validateMoney(BigDecimal value) {
        if (value != null && (value.signum() < 0 || value.stripTrailingZeros().scale() > 2 || value.precision() - value.scale() > 12))
            throw new BusinessException("Reported totals must be non-negative USD amounts with no more than two decimal places. Leave unknown totals blank; enter 0 only when confirmed.");
    }
    private static boolean sameMoney(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }
}
