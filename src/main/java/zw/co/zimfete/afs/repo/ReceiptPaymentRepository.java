package zw.co.zimfete.afs.repo;

import org.springframework.data.jpa.repository.JpaRepository;
import zw.co.zimfete.afs.domain.ReceiptPayment;

public interface ReceiptPaymentRepository extends JpaRepository<ReceiptPayment, Long> {
    boolean existsByBranchIdAndNumberKey(Long branchId, String numberKey);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select p from ReceiptPayment p where p.branch.id = :branchId and p.numberKey = :numberKey")
    java.util.Optional<ReceiptPayment> findForNumberReservation(
            @org.springframework.data.repository.query.Param("branchId") Long branchId,
            @org.springframework.data.repository.query.Param("numberKey") String numberKey);
}
