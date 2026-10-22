package zw.co.zimfete.afs.config;

import java.util.HashSet;
import java.util.Locale;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import zw.co.zimfete.afs.domain.ReceiptPayment;
import zw.co.zimfete.afs.repo.ReceiptRepository;
import zw.co.zimfete.afs.repo.ReceiptPaymentRepository;

/** Existing receipt rows become single allocations with their IDs and audit fields untouched. */
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "afs.legacy-upgrade.enabled", havingValue = "true")
@Order(-100)
public class ReceiptPaymentUpgrade implements ApplicationRunner {
    private final ReceiptRepository receipts;
    private final ReceiptPaymentRepository payments;
    public ReceiptPaymentUpgrade(ReceiptRepository receipts, ReceiptPaymentRepository payments) {
        this.receipts = receipts;
        this.payments = payments;
    }
    @Override @Transactional
    public void run(ApplicationArguments arguments) {
        var all = receipts.findAll();
        var keys = new HashSet<String>();
        for (var receipt : all) {
            if (receipt.getPayment() != null) continue;
            String key = receipt.getBranch().getId() + ":" + receipt.getReceiptNo().trim().toUpperCase(Locale.ROOT);
            if (!keys.add(key)) throw new IllegalStateException("Legacy receipts contain a duplicate physical number in one branch. Resolve it before upgrading; no receipts have been changed.");
        }
        for (var receipt : all) {
            if (receipt.getPayment() != null) continue;
            receipt.setPayment(payments.save(new ReceiptPayment(receipt.getBranch(), receipt.getReceiptNo(), receipt.getAmount())));
            receipt.getPayment().getAllocations().add(receipt);
        }
        receipts.flush();
    }
}
