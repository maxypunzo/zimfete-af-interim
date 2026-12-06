package zw.co.zimfete.afs.repo;
import java.util.*;
import java.time.LocalDate;
import org.springframework.data.jpa.repository.JpaRepository;
import zw.co.zimfete.afs.domain.SavingsEntry;
public interface SavingsEntryRepository extends JpaRepository<SavingsEntry, Long> {
    List<SavingsEntry> findByAccountIdOrderByDateAscIdAsc(Long accountId);
    List<SavingsEntry> findByDateBetweenOrderByDateAscIdAsc(LocalDate from, LocalDate to);
    boolean existsByReceiptId(Long receiptId);
    boolean existsByBranchIdAndReferenceIgnoreCaseAndKind(Long branchId, String reference, SavingsEntry.Kind kind);
}
