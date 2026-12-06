package zw.co.zimfete.afs;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import java.io.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.apache.poi.ss.usermodel.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.test.web.servlet.MockMvc;
import zw.co.zimfete.afs.domain.*;
import zw.co.zimfete.afs.repo.*;
import zw.co.zimfete.afs.service.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:district-expenditure-test;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc @WithMockUser
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Transactional
class DistrictExpenditureReturnTest {
    static final LocalDate DAY = LocalDate.of(2026,10,26);
    @Autowired BranchRepository branches;
    @Autowired ExpenseRepository expenses;
    @Autowired ReceiptRepository receipts;
    @Autowired DistrictDailyReturnRepository declarations;
    @Autowired DistrictDailyReturnService daily;
    @Autowired DistrictReturnReportService coverage;
    @Autowired ExpenseReviewService review;
    @Autowired ReportService reports;
    @Autowired ExcelImportService importer;
    @Autowired ExcelExportService excel;
    @Autowired MockMvc mvc;
    Branch branch(String code) { return branches.findByCode(code).orElseThrow(); }
    static BigDecimal money(String value) { return new BigDecimal(value); }
    static void row(Sheet sheet, int index, Object... values) {
        Row row=sheet.createRow(index);
        for (int i=0;i<values.length;i++) {
            Object value=values[i]; if(value==null) continue;
            if(value instanceof Number n) row.createCell(i).setCellValue(n.doubleValue());
            else if(value instanceof LocalDate d) row.createCell(i).setCellValue(d);
            else row.createCell(i).setCellValue(value.toString());
        }
    }
    static byte[] bytes(Workbook workbook) throws Exception {
        var out=new ByteArrayOutputStream();workbook.write(out);return out.toByteArray();
    }
    ExcelImportService.ImportResult importFile(byte[] data, Branch b) throws Exception { return importer.importReturn(new ByteArrayInputStream(data),b.getId()); }

    @Test void importsExpensesAndDailyControlsOnceWithoutMovingDelayedPaymentOrCountingReviewAsCost() throws Exception {
        Branch b=branch("WED");byte[] file;
        try(Workbook wb=WorkbookFactory.create(new ByteArrayInputStream(excel.districtReturnTemplate(b.getId())))) {
            row(wb.getSheet("Receipts"),1,DAY,"EXP-TEST-JOIN","JOINING_FEE","Expense","Testpayer",null,null,null,null,null,null,"WAR_COLLABORATOR",null,null,null,null,null,10);
            Sheet expenditure=wb.getSheet("Expenditure");
            row(expenditure,1,DAY,"E-1","Transport","Fuel","Director",40,"Clerk",DAY,"OPERATING","USD");
            row(expenditure,2,DAY,"E-2","Other","Account payment as reported","Account",60,"Clerk",DAY,"REVIEW","USD","Clarify recipient and purpose");
            row(expenditure,3,DAY.minusDays(2),"E-3","Transport","Saturday induction transport","Coordinators",32,"Clerk",DAY,"OPERATING","USD");
            row(wb.getSheet("Daily return"),1,DAY,DAY,4,4,10,132,"Clerk","Test declaration");
            Sheet summary=wb.getSheet("Summary");
            summary.getRow(2).getCell(1).removeFormula();summary.getRow(2).getCell(1).setCellValue(DAY);
            summary.getRow(3).getCell(1).removeFormula();summary.getRow(3).getCell(1).setCellValue(DAY);
            wb.getCreationHelper().createFormulaEvaluator().evaluateAll();
            Map<String,Double> totals=new HashMap<>();
            for(Row r:summary) if(r.getCell(0)!=null && r.getCell(2)!=null && r.getCell(2).getCellType()==CellType.FORMULA)
                totals.put(r.getCell(0).getStringCellValue(),r.getCell(2).getNumericCellValue());
            assertThat(totals.get("Total spent")).isEqualTo(40);
            assertThat(totals.get("Payments awaiting review (excluded above)")).isEqualTo(60);
            assertThat(totals.get("Collections less recorded operating costs")).isEqualTo(-30);
            file=bytes(wb);
        }
        var result=importFile(file,b);
        assertThat(result.getPosted()).as(result.rows().toString()).isEqualTo(5);
        assertThat(result.getErrors()).isZero();
        assertThat(importFile(file,b).getSkipped()).isEqualTo(5);
        assertThat(expenses.find(DAY.minusDays(2),DAY,b.getId())).hasSize(3);
        var cash=reports.cashReport(DAY,DAY,b.getId());
        assertThat(cash.expensesTotal()).isEqualByComparingTo("40");
        assertThat(cash.getReviewPaymentsTotal()).isEqualByComparingTo("60");
        assertThat(reports.cashReport(DAY.minusDays(2),DAY.minusDays(2),b.getId()).expensesTotal()).isEqualByComparingTo("32");
        var declaration=coverage.coverage(DAY,DAY,b.getId()).rows().get(0);
        assertThat(declaration.reportedPaymentLines()).isEqualByComparingTo("132");
        assertThat(declaration.followup()).contains("classification","delayed").doesNotContain("differ from itemised");
        Expense pending=expenses.findByBranchIdAndVoucherNoIgnoreCase(b.getId(),"E-2").get(0);
        review.classifyAsOperating(pending.getId(),"Allowances","Approved allowance evidenced by signed claim","afm");
        assertThat(reports.cashReport(DAY,DAY,b.getId()).expensesTotal()).isEqualByComparingTo("100");
        assertThat(importFile(file,b).getSkipped()).isEqualTo(5); // Re-import must not revert classification.
        assertThat(pending.getReviewNotes()).contains("afm","signed claim");
        mvc.perform(get("/reports/daily").param("from",DAY.toString()).param("branchId",b.getId().toString())).andExpect(status().isOk());
        mvc.perform(get("/expenses").param("from",DAY.minusDays(2).toString()).param("to",DAY.toString())).andExpect(status().isOk());
    }

    @Test void explicitZeroUnknownAndMissingRemainDifferentAndDeclarationsNeverCreateCash() throws Exception {
        daily.record(branch("MTK").getId(),DAY,DAY,1,7,BigDecimal.ZERO,BigDecimal.ZERO,"Clerk",null);
        daily.record(branch("GMZ").getId(),DAY,DAY,null,null,null,null,"Clerk",null);
        var c=coverage.coverage(DAY,DAY,null);
        long roster=branches.findAll().stream().filter(Branch::isOperating).count();
        assertThat(c.expected()).isEqualTo(roster);assertThat(c.received()).isEqualTo(2);assertThat(c.getMissing()).isEqualTo(roster-2);
        assertThat(c.rows().stream().filter(r->r.branch().getCode().equals("MTK")).findFirst().orElseThrow().status()).isEqualTo("Received");
        assertThat(c.rows().stream().filter(r->r.branch().getCode().equals("GMZ")).findFirst().orElseThrow().followup()).contains("not reported","unknown");
        assertThat(c.rows().stream().filter(r->r.branch().getCode().equals("MDZ")).findFirst().orElseThrow().status()).isEqualTo("Missing");
        assertThat(c.branches().stream().filter(r->r.branch().getCode().equals("GMZ")).findFirst().orElseThrow().physical()).isNull();
        assertThat(c.branches().stream().filter(r->r.branch().getCode().equals("MTK")).findFirst().orElseThrow().physical()).isEqualTo(1L);
        assertThat(reports.cashReport(DAY,DAY,null).receiptsTotal()).isEqualByComparingTo("0");
        assertThat(reports.cashReport(DAY,DAY,null).expensesTotal()).isEqualByComparingTo("0");
        mvc.perform(get("/reports/daily").param("from",DAY.toString()).param("all","true"))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("Confirmed zero")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Not reported")));
    }

    @Test void mismatchedDatesAndConflictingDeclarationsRequireEvidenceAndKeepCorrectionHistory() {
        Long b=branch("MRE").getId();
        assertThatThrownBy(()->daily.record(b,DAY,DAY.minusYears(1),0,2,money("666"),money("35"),"Clerk",null)).hasMessageContaining("date/year");
        assertThat(declarations.findByBranchIdAndReportDate(b,DAY)).isEmpty();
        daily.record(b,DAY,DAY,0,2,money("666"),money("35"),"Clerk","Original source");
        assertThatThrownBy(()->daily.record(b,DAY,DAY,0,2,money("666"),money("32"),"Clerk",null)).hasMessageContaining("not overwritten");
        assertThatThrownBy(()->daily.correct(b,DAY,DAY,0,2,money("666"),money("32"),"Clerk",null," ","afm")).hasMessageContaining("evidence");
        daily.correct(b,DAY,DAY,0,2,money("666"),money("32"),"Clerk","Corrected claim","Clerk confirmed the $3 was not paid","afm");
        var saved=declarations.findByBranchIdAndReportDate(b,DAY).orElseThrow();
        assertThat(saved.getReportedExpenditure()).isEqualByComparingTo("32");
        assertThat(saved.getCorrections()).contains("payments=35","Original source","afm","not paid");
    }

    @Test
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void rowErrorsDoNotRollBackValidPaymentsAndForeignCurrencyIsNotGuessed() throws Exception {
        Branch b=branch("GMZ");LocalDate day=LocalDate.of(2020,1,20);byte[] file;
        try(Workbook wb=WorkbookFactory.create(new ByteArrayInputStream(excel.districtReturnTemplate(b.getId())))) {
            row(wb.getSheet("Expenditure"),1,day,"ATOMIC-EXP-1","Transport","Taxi","Driver",5,"Clerk",day,"OPERATING","USD");
            row(wb.getSheet("Expenditure"),2,day,"ATOMIC-EXP-2","Stationery & printing","Receipt books","Supplier",12,"Clerk",day,"OPERATING","ZMW");
            row(wb.getSheet("Daily return"),1,day,day,0,0,0,17,"Clerk",null);
            file=bytes(wb);
        }
        var result=importFile(file,b);
        assertThat(result.getPosted()).as(result.rows().toString()).isEqualTo(2);assertThat(result.getErrors()).isEqualTo(1);
        assertThat(result.getAttentionRows().get(0).message()).contains("currency");
        assertThat(result.getAttentionRows().get(0).reference()).isEqualTo("ATOMIC-EXP-2");
        assertThat(reports.cashReport(day,day,b.getId()).expensesTotal()).isEqualByComparingTo("5");
        assertThat(coverage.coverage(day,day,b.getId()).rows().get(0).followup()).contains("$12.00");
        try(Workbook wb=WorkbookFactory.create(new ByteArrayInputStream(file))) {
            wb.getSheet("Expenditure").getRow(1).getCell(0).setCellValue(day.plusDays(1).toString());
            var changed=importFile(bytes(wb),b);
            assertThat(changed.getAttentionRows()).anyMatch(r->r.message().contains("different date"));
            assertThat(expenses.findByBranchIdAndVoucherNoIgnoreCase(b.getId(),"ATOMIC-EXP-1")).hasSize(1);
        }
    }

    private void receipt(String code, ReceiptType type, String amount, int index) {
        Receipt r=new Receipt();r.setBranch(branch(code));r.setReceiptDate(DAY);r.setType(type);r.setAmount(money(amount));
        r.setReceiptNo("DAILY-SAMPLE-"+index);receipts.save(r);
    }
    private void payment(String code, String amount, boolean pending, boolean delayed, int index) {
        Expense e=new Expense();e.setBranch(branch(code));e.setExpenseDate(delayed?DAY.minusDays(2):DAY);e.setReportDate(DAY);
        e.setCategory("Other");e.setDescription("Synthetic report test payment");e.setPayee("Test recipient");
        e.setVoucherNo("DAILY-EXP-"+index);e.setAmount(money(amount));e.setReviewRequired(pending);expenses.save(e);
    }
    @Test void consolidatedSevenBranchExampleSeparatesReportedPaymentsFromActualDateLedgerAndExportsCoverage() throws Exception {
        String[] codes={"MTK","WED","GMZ","MDA","UMP","SEK","MRE"};
        int[] physical={1,4,0,6,0,0,0},phone={7,4,8,5,0,0,2};
        String[] collected={"0","10","0","386","0","0","666"},paid={"0","132","0","20","0","0","35"};
        for(int i=0;i<codes.length;i++) daily.record(branch(codes[i]).getId(),DAY,DAY,physical[i],phone[i],money(collected[i]),money(paid[i]),"Test clerk","Synthetic fixture, not a live import");
        receipt("WED",ReceiptType.JOINING_FEE,"10",1);receipt("MDA",ReceiptType.JOINING_FEE,"40",2);
        receipt("MDA",ReceiptType.SUBSCRIPTION,"6",3);receipt("MDA",ReceiptType.ACCOUNT_OPENING,"300",4);receipt("MDA",ReceiptType.OTHER_INCOME,"40",5);
        receipt("MRE",ReceiptType.JOINING_FEE,"10",6);receipt("MRE",ReceiptType.SUBSCRIPTION,"6",7);receipt("MRE",ReceiptType.ASSET_DEPOSIT,"650",8);
        payment("WED","72",false,false,1);payment("WED","60",true,false,2);payment("MDA","20",false,false,3);
        payment("MRE","32",false,true,4);payment("MRE","3",true,false,5);expenses.flush();receipts.flush();
        var c=coverage.coverage(DAY,DAY,null);var cash=reports.cashReport(DAY,DAY,null);
        long roster=branches.findAll().stream().filter(Branch::isOperating).count();
        assertThat(c.received()).isEqualTo(7);assertThat(c.expected()).isEqualTo(roster);
        assertThat(c.getPercent()).isEqualByComparingTo(BigDecimal.valueOf(700).divide(BigDecimal.valueOf(roster),2,java.math.RoundingMode.HALF_UP));
        assertThat(c.physical()+c.phone()).isEqualTo(37);assertThat(c.declaredCollections()).isEqualByComparingTo("1062");
        assertThat(c.declaredPayments()).isEqualByComparingTo("187");
        assertThat(c.declaredCollections().subtract(c.declaredPayments())).isEqualByComparingTo("875");
        assertThat(cash.receiptsTotal()).isEqualByComparingTo("1062");assertThat(cash.getDeposits()).isEqualByComparingTo("650");
        assertThat(cash.expensesTotal()).isEqualByComparingTo("92");assertThat(cash.getReviewPaymentsTotal()).isEqualByComparingTo("63");
        assertThat(cash.net()).isEqualByComparingTo("970"); // Review payments and Saturday's payment are not Monday's confirmed costs.
        assertThat(reports.monthly(YearMonth.from(DAY),null).totals().expensesTotal()).isEqualByComparingTo("124");
        assertThat(coverage.whatsapp(c)).contains("7 / "+roster,"Mudzi","not extra cash");
        assertThat(c.rows().stream().filter(r->r.branch().getCode().equals("WED")).findFirst().orElseThrow().followup()).contains("$122.00","opening cash");
        assertThat(reports.whatsappText(cash)).contains("not a confirmed closing cash balance","not earned income or profit");
        try(Workbook wb=WorkbookFactory.create(new ByteArrayInputStream(excel.monthly(YearMonth.from(DAY),null)))) {
            assertThat(wb.getSheet("Return coverage")).isNotNull();assertThat(wb.getSheet("Payment detail")).isNotNull();
        }
        mvc.perform(get("/reports/monthly").param("month",YearMonth.from(DAY).toString())).andExpect(status().isOk());
        mvc.perform(get("/reports/daily").param("from",DAY.toString()).param("all","true")).andExpect(status().isOk());
    }

    @Test void manualWhatsAppDeclarationAndClassificationFormsKeepControlTotalsOutOfCash() throws Exception {
        Long b=branch("MTK").getId();
        mvc.perform(get("/district-daily").param("branchId",b.toString()).param("date",DAY.toString())).andExpect(status().isOk());
        mvc.perform(post("/district-daily").with(csrf()).param("branchId",b.toString()).param("reportDate",DAY.toString())
                .param("sourceDate",DAY.toString()).param("physicalInquiries","1").param("phoneInquiries","7")
                .param("reportedCollections","0").param("reportedExpenditure","60"))
                .andExpect(status().is3xxRedirection());
        assertThat(reports.cashReport(DAY,DAY,b).expensesTotal()).isEqualByComparingTo("0");
        mvc.perform(post("/expenses").with(csrf()).param("branchId",b.toString()).param("expenseDate",DAY.toString())
                .param("voucherNo","MANUAL-REVIEW-1").param("description","Unclear claim").param("payee","Reported recipient")
                .param("category","Other").param("amount","60").param("paymentKind","REVIEW").param("currency","USD"))
                .andExpect(status().is3xxRedirection());
        Expense saved=expenses.findByBranchIdAndVoucherNoIgnoreCase(b,"MANUAL-REVIEW-1").get(0);
        assertThat(reports.cashReport(DAY,DAY,b).getReviewPaymentsTotal()).isEqualByComparingTo("60");
        mvc.perform(get("/expenses").param("from",DAY.toString()).param("to",DAY.toString())).andExpect(status().isOk());
        mvc.perform(post("/expenses/"+saved.getId()+"/classify").with(csrf()).param("category","Transport").param("reason","Signed transport voucher confirmed"))
                .andExpect(status().is3xxRedirection());
        assertThat(reports.cashReport(DAY,DAY,b).expensesTotal()).isEqualByComparingTo("60");
        assertThat(saved.getReviewNotes()).contains("user","Signed transport voucher");
    }

    @Test void legacySevenColumnExpenditureStillImportsAndNewTemplateRequiresCurrencyAndKind() throws Exception {
        Branch b=branch("UMP");
        try(Workbook wb=WorkbookFactory.create(new ByteArrayInputStream(excel.districtReturnTemplate(b.getId())))) {
            Sheet e=wb.getSheet("Expenditure");
            row(e,1,DAY,"LEGACY-EXP","Transport","Taxi","Driver",5,"Clerk");
            var failed=importFile(bytes(wb),b);
            assertThat(failed.getErrors()).isEqualTo(1);
            assertThat(failed.getAttentionRows().get(0).message()).contains("Currency");
            e.getRow(0).removeCell(e.getRow(0).getCell(9));
            e.getRow(0).removeCell(e.getRow(0).getCell(8));
            var legacy=importFile(bytes(wb),b);
            assertThat(legacy.getPosted()).as(legacy.rows().toString()).isEqualTo(1);
            assertThat(reports.cashReport(DAY,DAY,b.getId()).expensesTotal()).isEqualByComparingTo("5");
        }
    }
}
