package zw.co.zimfete.afs;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.io.ByteArrayInputStream;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.transaction.annotation.Transactional;
import zw.co.zimfete.afs.domain.*;
import zw.co.zimfete.afs.repo.*;
import zw.co.zimfete.afs.service.ActivityReportService;
import zw.co.zimfete.afs.service.ActivityReportService.Activity;

@SpringBootTest
@AutoConfigureMockMvc
@WithMockUser
@Transactional
class ActivityReportTest {
    @Autowired ActivityReportService reports;
    @Autowired ReceiptRepository receipts;
    @Autowired ReceiptPaymentRepository payments;
    @Autowired AssetAccountRepository accounts;
    @Autowired ClientRepository clients;
    @Autowired BranchRepository branches;
    @Autowired org.springframework.test.web.servlet.MockMvc mvc;
    final LocalDate from = LocalDate.of(2024, 2, 1), to = LocalDate.of(2024, 2, 29);
    Receipt receipt(String code, String no, LocalDate date, ReceiptType type, String amount) {
        Receipt r = new Receipt(); r.setBranch(branches.findByCode(code).orElseThrow());
        r.setReceiptNo(no); r.setReceiptDate(date); r.setType(type); r.setAmount(new BigDecimal(amount));
        r.setRecordedPayer("Report payer"); return receipts.save(r);
    }
    @Test void filtersDatesBranchActivityReversalsAndBalancesAndExportsSameRows() throws Exception {
        receipt("MRE", "FIRST", from, ReceiptType.LOAN_REPAYMENT, "10");
        receipt("MRE", "LAST", to, ReceiptType.LOAN_REPAYMENT, "20");
        receipt("GMZ", "OTHER", from, ReceiptType.LOAN_REPAYMENT, "40");
        receipt("MRE", "BEFORE", from.minusDays(1), ReceiptType.LOAN_REPAYMENT, "50");
        receipt("MRE", "AFTER", to.plusDays(1), ReceiptType.LOAN_REPAYMENT, "60");
        receipt("MRE", "REVERSED", from, ReceiptType.LOAN_REPAYMENT, "70").setReversed(true);
        receipt("MRE", "BF", from, ReceiptType.LOAN_REPAYMENT, "80").setSource(Receipt.SOURCE_OPENING_BALANCE);
        receipt("MRE", "DEPOSIT", from, ReceiptType.ASSET_DEPOSIT, "90");
        Long id = branches.findByCode("MRE").orElseThrow().getId();
        var report = reports.report(Activity.LOAN_REPAYMENT, from, to, id);
        assertThat(report.rows()).extracting(ActivityReportService.Row::reference).containsExactly("LAST", "FIRST");
        assertThat(report.total()).isEqualByComparingTo("30");
        assertThat(reports.report(Activity.LOAN_REPAYMENT, from, to, null).total()).isEqualByComparingTo("70");
        var response = mvc.perform(get("/reports/activity/download.xlsx").param("month", "2024-02")
                .param("branchId", id.toString())).andExpect(status().isOk()).andReturn().getResponse();
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(response.getContentAsByteArray()))) {
            assertThat(book.getSheetAt(0).getRow(5).getCell(4).getStringCellValue()).isEqualTo("LAST");
            assertThat(book.getSheetAt(0).getRow(7).getCell(7).getNumericCellValue()).isEqualTo(30);
        }
        mvc.perform(get("/reports/activity").param("month", "2024-02").param("branchId", id.toString()))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("FIRST")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("REVERSED"))));
    }
    @Test void accountsUseOpeningDateWithoutRequiringProjectOrPaymentAndRenderEmptyReports() throws Exception {
        Branch branch = branches.findByCode("MRE").orElseThrow();
        Client c = new Client(); c.setFirstName("Opened report client"); c.setBranch(branch);
        c.setClientNo("ACTIVITY-CLIENT"); c.setDateRegistered(from); clients.save(c);
        for (LocalDate date : new LocalDate[]{from, to, to.plusDays(1), null}) {
            AssetAccount a = new AssetAccount(); a.setClient(c); a.setBranch(branch); a.setOpenedDate(date); accounts.save(a);
        }
        var r = reports.report(Activity.ACCOUNTS_OPENED, from, to, branch.getId());
        assertThat(r.rows()).hasSize(2); assertThat(r.rows()).allMatch(row -> row.amount() == null);
        mvc.perform(get("/reports/activity").param("activity", "ACCOUNTS_OPENED").param("month", "2024-02"))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("Opened report client")));
        mvc.perform(get("/reports/activity").param("activity", "ASSET_DEPOSIT").param("month", "2024-03"))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("No matching records")));
    }
    @Test void splitReceiptReportsOnlySelectedAllocation() {
        Receipt opening = receipt("MRE", "SPLIT", from, ReceiptType.ACCOUNT_OPENING, "5");
        Receipt deposit = receipt("MRE", "SPLIT", from, ReceiptType.ASSET_DEPOSIT, "30");
        ReceiptPayment payment = payments.save(new ReceiptPayment(opening.getBranch(), "SPLIT", new BigDecimal("35")));
        opening.setPayment(payment); deposit.setPayment(payment);
        assertThat(reports.report(Activity.ACCOUNT_OPENING, from, to, null).total()).isEqualByComparingTo("5");
        assertThat(reports.report(Activity.ASSET_DEPOSIT, from, to, null).total()).isEqualByComparingTo("30");
    }
}
