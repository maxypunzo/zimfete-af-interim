package zw.co.zimfete.afs.repo;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import zw.co.zimfete.afs.domain.ReceiptAllocationChange;

public interface ReceiptAllocationChangeRepository extends JpaRepository<ReceiptAllocationChange, Long> {
    List<ReceiptAllocationChange> findByReceiptIdOrderByIdDesc(Long receiptId);
}
