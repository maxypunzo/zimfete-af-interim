package zw.co.zimfete.afs.repo;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import zw.co.zimfete.afs.domain.Branch;

public interface BranchRepository extends JpaRepository<Branch, Long> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select b from Branch b where b.id = :id")
    Optional<Branch> lockForReturn(@org.springframework.data.repository.query.Param("id") Long id);
    Optional<Branch> findByCode(String code);

    Optional<Branch> findFirstByHeadOfficeTrue();

    List<Branch> findAllByOrderByHeadOfficeDescNameAsc();
}
