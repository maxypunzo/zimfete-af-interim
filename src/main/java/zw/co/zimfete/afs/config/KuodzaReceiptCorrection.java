package zw.co.zimfete.afs.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import zw.co.zimfete.afs.service.KuodzaReceiptCorrectionService;

/** Explicit one-off switch; ordinary starts never apply a customer-specific correction. */
@Component @Order(-90)
@ConditionalOnProperty(name = {"afs.legacy-upgrade.enabled", "afs.correct-kuodza-receipt-4802"}, havingValue = "true")
public class KuodzaReceiptCorrection implements ApplicationRunner {
    private final KuodzaReceiptCorrectionService correction;
    public KuodzaReceiptCorrection(KuodzaReceiptCorrectionService correction) { this.correction = correction; }
    @Override public void run(ApplicationArguments args) { correction.apply(); }
}
