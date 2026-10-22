package zw.co.zimfete.afs.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import zw.co.zimfete.afs.domain.*;
import zw.co.zimfete.afs.repo.ProjectRepository;

/** Current cumulative deposits per project, independent of receipt-date filters. */
@Service
@Transactional(readOnly = true)
public class AssessmentRegisterService {
    private static final BigDecimal RATE = new BigDecimal("0.30");
    private final ProjectRepository projects;

    public AssessmentRegisterService(ProjectRepository projects) { this.projects = projects; }

    public List<Row> rows(Long branchId, AssetType assetType, String assessment) {
        return projects.findAllOrdered().stream()
                .filter(p -> branchId == null || p.getBranch().getId().equals(branchId))
                .filter(p -> assetType == null || p.getAssetType() == assetType)
                .filter(p -> p.getTotalDeposited().signum() > 0)
                .map(Row::from)
                .filter(r -> matches(r, assessment))
                .sorted(Comparator.comparing(Row::eligible).reversed()
                        .thenComparing(Row::percent, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(r -> r.project().getClient().getFullName())
                        .thenComparing(r -> r.project().getId()))
                .toList();
    }

    public static boolean matches(Row r, String assessment) {
        return switch (assessment == null ? "all" : assessment) {
                    case "ready" -> r.eligible();
                    case "below" -> "Below 30%".equals(r.assessmentStatus());
                    case "missing" -> "Quotation needed".equals(r.assessmentStatus());
                    case "history" -> r.project().getStatus() == ProjectStatus.HISTORY_REVIEW;
                    default -> true;
                };
    }

    public record Row(Project project, BigDecimal deposited, BigDecimal percent,
                      BigDecimal assessmentTarget, BigDecimal shortfall,
                      boolean eligible, String assessmentStatus) {
        public static Row from(Project p) {
            BigDecimal cost = p.getQuotationCost(), deposit = p.getTotalDeposited();
            boolean quoted = cost != null && cost.signum() > 0;
            BigDecimal exactTarget = quoted ? cost.multiply(RATE) : null;
            BigDecimal target = quoted ? exactTarget.setScale(2, RoundingMode.CEILING) : null;
            // Round down for display so a client below 30% never appears to have reached it.
            BigDecimal percent = quoted ? deposit.multiply(new BigDecimal("100"))
                    .divide(cost, 2, RoundingMode.DOWN) : null;
            boolean waiting = !p.getAccount().isClosed() && !p.isLoanStarted()
                    && (p.getStatus() == ProjectStatus.SAVING || p.getStatus() == ProjectStatus.THRESHOLD_MET);
            boolean eligible = waiting && quoted && deposit.compareTo(exactTarget) >= 0;
            String label = p.getAccount().isClosed() ? "Account closed"
                    : !waiting ? p.getStatus().getLabel()
                    : !quoted ? "Quotation needed" : eligible ? "Ready for assessment" : "Below 30%";
            return new Row(p, deposit, percent, target,
                    quoted ? target.subtract(deposit).max(BigDecimal.ZERO) : null, eligible, label);
        }
    }
}
