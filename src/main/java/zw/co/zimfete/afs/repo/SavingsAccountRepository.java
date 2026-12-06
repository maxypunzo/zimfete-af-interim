package zw.co.zimfete.afs.repo;
import java.util.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import zw.co.zimfete.afs.domain.SavingsAccount;
public interface SavingsAccountRepository extends JpaRepository<SavingsAccount, Long> {
    Optional<SavingsAccount> findByClientId(Long clientId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from SavingsAccount a where a.id=:id")
    Optional<SavingsAccount> lock(@Param("id") Long id);
}
