package zw.co.zimfete.afs;

import static org.assertj.core.api.Assertions.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import zw.co.zimfete.afs.domain.*;
import zw.co.zimfete.afs.repo.*;
import zw.co.zimfete.afs.service.*;

@SpringBootTest @Transactional
class KuodzaReceiptCorrectionTest {
    @Autowired ClientService clients;
    @Autowired AccountService accounts;
    @Autowired ProjectService projects;
    @Autowired ReceiptService receipts;
    @Autowired ReceiptRepository repository;
    @Autowired BranchRepository branches;
    @Autowired ReportService reports;
    @Autowired KuodzaReceiptCorrectionService correction;
    private final LocalDate firstDay = LocalDate.of(2026, 8, 1);
    private final LocalDate paymentDay = LocalDate.of(2026, 10, 8);

    private AssetAccount open(Client client, String accountNo, String fee, String receiptNo, LocalDate day) {
        AccountRequest request = new AccountRequest();
        request.setAccountNo(accountNo);
        request.setOpeningFeeAmount(new BigDecimal(fee));
        request.setOpeningReceiptNo(receiptNo);
        request.setOpenedDate(day);
        return accounts.open(client.getId(), request, null, "MANUAL");
    }
    private Project project(AssetAccount account) {
        ProjectRequest request = new ProjectRequest();
        request.setAssetType(AssetType.IRRIGATION);
        request.setQuotationCost(new BigDecimal("1000"));
        return projects.create(account.getId(), request, "MANUAL");
    }
    @Test void confirmedCorrectionPreservesIdsAndCashAndClosesEmptyAccidentalAccount() {
        RegistrationRequest person = new RegistrationRequest();
        person.setFirstName("Nicholas");
        person.setSurname("Kuodza");
        person.setBranchId(branches.findByCode("MRE").orElseThrow().getId());
        Client client = clients.register(person, "MANUAL");
        AssetAccount original = open(client, "MRW2601ME", "45", "4801", firstDay);
        AssetAccount accidental = open(client, "MRW2602ME", "5", "4208", paymentDay);
        Project target = project(original);
        Project mistaken = project(accidental);
        ReceiptRequest retry = new ReceiptRequest();
        retry.setAccountId(original.getId());
        retry.setType(ReceiptType.ACCOUNT_OPENING);
        retry.setAmount(new BigDecimal("5"));
        retry.setReceiptNo("MRW-R000002");
        retry.setReceiptDate(firstDay);
        Receipt opening = receipts.record(retry);
        ReceiptRequest deposit = new ReceiptRequest();
        deposit.setProjectId(mistaken.getId());
        deposit.setType(ReceiptType.ASSET_DEPOSIT);
        deposit.setAmount(new BigDecimal("30"));
        deposit.setReceiptNo("4802");
        deposit.setReceiptDate(paymentDay);
        Receipt asset = receipts.record(deposit);
        Long openingId = opening.getId();
        Long depositId = asset.getId();
        ReceiptPayment generatedHeader = opening.getPayment();
        correction.apply();
        correction.apply();
        assertThat(opening.getId()).isEqualTo(openingId);
        assertThat(asset.getId()).isEqualTo(depositId);
        assertThat(opening.getReceiptNo()).isEqualTo("4802");
        assertThat(opening.getReceiptDate()).isEqualTo(paymentDay);
        assertThat(opening.getDescription()).contains("MRW-R000002", firstDay.toString());
        assertThat(opening.getPayment()).isSameAs(asset.getPayment());
        assertThat(generatedHeader.getSupersededBy()).isSameAs(asset.getPayment());
        assertThat(asset.getPaymentTotal()).isEqualByComparingTo("35");
        assertThat(asset.getProject().getId()).isEqualTo(target.getId());
        assertThat(target.getTotalDeposited()).isEqualByComparingTo("30");
        assertThat(original.getOpeningFeePaid()).isEqualByComparingTo("50");
        assertThat(original.getActivatedDate()).isEqualTo(paymentDay);
        assertThat(accidental.isClosed()).isTrue();
        assertThat(accidental.getOpeningFeePaid()).isEqualByComparingTo("0");
        assertThat(mistaken.getStatus()).isEqualTo(ProjectStatus.CANCELLED);
        assertThat(repository.findByAccountIdOrderByReceiptDateAscIdAsc(accidental.getId())).allMatch(Receipt::isReversed);
        assertThat(reports.cashReport(paymentDay, paymentDay, null).receiptsTotal()).isEqualByComparingTo("35");
        assertThat(reports.cashReport(firstDay, firstDay, null).receiptsTotal()).isEqualByComparingTo("45");
        receipts.reverse(opening.getId(), "Whole physical payment reversed");
        assertThat(target.getTotalDeposited()).isEqualByComparingTo("0");
        assertThat(original.getOpeningFeeBalance()).isEqualByComparingTo("5");
    }
    @Test void refusesUnknownAccountIdentityWithoutGuessing() {
        assertThatThrownBy(correction::apply).isInstanceOf(BusinessException.class).hasMessageContaining("missing account MRW2601ME");
    }
}
