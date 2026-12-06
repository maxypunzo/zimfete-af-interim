package zw.co.zimfete.afs.repo;
import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;
import zw.co.zimfete.afs.domain.SavingsNotice;
public interface SavingsNoticeRepository extends JpaRepository<SavingsNotice, Long> {
    List<SavingsNotice> findByAccountIdOrderByIdDesc(Long accountId);
}
