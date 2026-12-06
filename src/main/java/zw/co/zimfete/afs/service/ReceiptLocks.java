package zw.co.zimfete.afs.service;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.Comparator;
import zw.co.zimfete.afs.domain.Receipt;
/** Serialize changes to all allocations of one physical receipt, then discard stale state. */
final class ReceiptLocks {
    private ReceiptLocks() {}
    static void lock(Receipt receipt,EntityManager em) {
        for (Receipt line:receipt.getAllocations().stream().sorted(Comparator.comparing(Receipt::getId)).toList()) {
            em.lock(line,LockModeType.PESSIMISTIC_WRITE);
            em.refresh(line);
        }
    }
}
