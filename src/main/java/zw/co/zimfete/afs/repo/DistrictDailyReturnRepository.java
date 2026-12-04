package zw.co.zimfete.afs.repo;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import zw.co.zimfete.afs.domain.DistrictDailyReturn;

public interface DistrictDailyReturnRepository extends JpaRepository<DistrictDailyReturn, Long> {
    Optional<DistrictDailyReturn> findByBranchIdAndReportDate(Long branchId, LocalDate date);
    List<DistrictDailyReturn> findByReportDateBetweenOrderByReportDateAsc(LocalDate from, LocalDate to);
}
