package zw.co.zimfete.afs.repo;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import zw.co.zimfete.afs.domain.AssetAccount;

public interface AssetAccountRepository extends JpaRepository<AssetAccount, Long> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from AssetAccount a where a.id = :id")
    Optional<AssetAccount> findForPayment(@Param("id") Long id);
    Optional<AssetAccount> findByAccountNoIgnoreCase(String accountNo);

    boolean existsByAccountNoIgnoreCase(String accountNo);

    List<AssetAccount> findByClientIdOrderByOpenedDateDesc(Long clientId);

    List<AssetAccount> findAllByOrderByOpenedDateDescIdDesc();

    @Query("select a from AssetAccount a where a.openedDate between :from and :to and (:branchId is null or a.branch.id = :branchId) order by a.openedDate desc, a.id desc")
    List<AssetAccount> findOpened(@Param("from") LocalDate from, @Param("to") LocalDate to, @Param("branchId") Long branchId);

    @Query("select count(a) from AssetAccount a where a.openedDate between :from and :to and (:branchId is null or a.branch.id = :branchId)")
    long countOpened(@Param("from") LocalDate from, @Param("to") LocalDate to, @Param("branchId") Long branchId);
}
