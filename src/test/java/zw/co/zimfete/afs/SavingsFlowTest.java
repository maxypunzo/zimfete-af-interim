package zw.co.zimfete.afs;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.math.BigDecimal;
import java.time.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.transaction.annotation.Transactional;
import zw.co.zimfete.afs.domain.*;
import zw.co.zimfete.afs.repo.*;
import zw.co.zimfete.afs.service.*;
@SpringBootTest(properties="spring.datasource.url=jdbc:h2:mem:savings-flow;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc @WithMockUser @Transactional
class SavingsFlowTest {
    @Autowired SavingsService service;
    @Autowired ClientService clients;
    @Autowired SavingsAccountRepository savings;
    @Autowired SavingsEntryRepository entries;
    @Autowired SavingsNoticeRepository notices;
    @Autowired ReceiptRepository receipts;
    @Autowired ReceiptService receiptService;
    @Autowired BranchRepository branches;
    @Autowired AssetAccountRepository assets;
    @Autowired ProjectService projects;
    @Autowired AccountService accounts;
    @Autowired ReportService reports;
    @Autowired SurveyRechannelService survey;
    @Autowired ReceiptAllocationService allocate;
    @Autowired org.springframework.test.web.servlet.MockMvc mvc;
    RegistrationRequest person(String name) {
        RegistrationRequest r=new RegistrationRequest(); r.setFirstName(name);
        r.setCategory(MemberCategory.WAR_VETERAN); r.setBranchId(branches.findByCode("MRE").orElseThrow().getId());
        r.setDateRegistered(LocalDate.now().minusDays(60)); return r;
    }
    SavingsAccount funded(String name) {
        var r=person(name); r.setOpenSavings(true); r.setSavingsDeposit(new BigDecimal("100")); r.setSavingsReceiptNo(name);
        var c=clients.register(r,"MANUAL"); return savings.findByClientId(c.getId()).orElseThrow();
    }
    Project project(Client c,AssetType type) {
        AccountRequest ar=new AccountRequest(); ar.setOpeningFeeAmount(BigDecimal.ZERO);
        var a=accounts.open(c.getId(),ar,null,"MANUAL");
        ProjectRequest pr=new ProjectRequest(); pr.setAssetType(type); pr.setQuotationCost(new BigDecimal("1000"));
        return projects.create(a.getId(),pr,"MANUAL");
    }
    Receipt deposit(Project p,String number) {
        ReceiptRequest r=new ReceiptRequest(); r.setProjectId(p.getId()); r.setType(ReceiptType.ASSET_DEPOSIT);
        r.setReceiptNo(number); r.setAmount(new BigDecimal("300")); return receiptService.record(r);
    }
    @Test void freeOpeningAndInitialDepositOnOnePageAndAllSavingsScreensRender() throws Exception {
        Long branch=branches.findByCode("MRE").orElseThrow().getId();
        long count=assets.count();
        mvc.perform(post("/clients/new").with(csrf()).param("branchId",branch.toString())
                .param("firstName","One step savings").param("category","WAR_VETERAN")
                .param("openSavings","true").param("savingsDeposit","100").param("savingsReceiptNo","SAV-ONE"))
                .andExpect(status().is3xxRedirection());
        var r=receipts.findByBranchIdAndReceiptNoIgnoreCaseOrderByIdAsc(branch,"SAV-ONE").get(0);
        assertThat(r.getType()).isEqualTo(ReceiptType.SAVINGS_DEPOSIT);
        assertThat(assets.count()).isEqualTo(count);
        assertThat(r.getAmount()).isEqualByComparingTo("100");
        Long id=r.getSavingsAccount().getId();
        mvc.perform(get("/savings/"+id)).andExpect(status().isOk());
        mvc.perform(get("/savings/"+id+"/statement.xlsx")).andExpect(status().isOk());
        mvc.perform(get("/savings")).andExpect(status().isOk());
        mvc.perform(get("/clients/new").param("savings","true")).andExpect(status().isOk());
        mvc.perform(get("/receipts/"+r.getId())).andExpect(status().isOk());
        mvc.perform(get("/reports/daily").param("all","true")).andExpect(status().isOk());
        mvc.perform(get("/reports/monthly")).andExpect(status().isOk());
    }
    @Test void depositIsCountedAsCashOnceAndInterestNeverAsCash() {
        var a=funded("cash-test"); Long id=a.getId(); LocalDate date=a.getOpenedDate();
        var cash=reports.cashReport(date,LocalDate.now(),a.getBranch().getId());
        assertThat(cash.getSavingsDeposits()).isEqualByComparingTo("100");
        assertThat(cash.incomeTotal()).isZero();
        assertThat(cash.savingsInterestAccrued()).isEqualByComparingTo("21");
        assertThat(service.balance(id,LocalDate.now()).getTotal()).isEqualByComparingTo("121");
        assertThatThrownBy(() -> service.deposit(id,new BigDecimal("1"),"cash-test",LocalDate.now(),"Cash","clerk")).isInstanceOf(BusinessException.class);
    }
    @Test void transferReducesProjectWithoutCreatingCashAndCannotBeMovedTwiceOrReversed() {
        var a=funded("transfer-test"); var p=project(a.getClient(),AssetType.PIGGERY); var r=deposit(p,"ASSET-TO-SAV");
        BigDecimal before=reports.cashReport(LocalDate.now(),LocalDate.now(),null).receiptsTotal();
        service.transfer(a.getId(),r.getId(),"Client chose savings",false,"clerk");
        assertThat(p.getTotalDeposited()).isZero(); assertThat(p.getThresholdReachedDate()).isNull();
        assertThat(service.balance(a.getId(),LocalDate.now()).getTotal()).isEqualByComparingTo("421");
        assertThat(reports.cashReport(LocalDate.now(),LocalDate.now(),null).receiptsTotal()).isEqualByComparingTo(before);
        assertThat(r.isAllocatableDeposit()).isFalse(); assertThat(r.isTransferredToSavings()).isTrue();
        assertThatThrownBy(() -> service.transfer(a.getId(),r.getId(),"Again",false,"clerk")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> receiptService.reverse(r.getId(),"Wrong")).isInstanceOf(BusinessException.class);
    }
    @Test void withdrawalNoticeEnforcesSevenToFourteenDaysAndPaymentIsIdempotentCashOutflow() throws Exception {
        var a=funded("notice-test");
        assertThatThrownBy(() -> service.notice(a.getId(),SavingsNotice.Mode.INTEREST,new BigDecimal("10"),6,"Decision","boss")).isInstanceOf(BusinessException.class);
        var n=service.notice(a.getId(),SavingsNotice.Mode.INTEREST,new BigDecimal("10"),14,"Liquidity decision","boss");
        assertThatThrownBy(() -> service.pay(a.getId(),n.getId(),"PAY-1","cashier")).hasMessageContaining("not due");
        n.setNoticeDate(LocalDate.now().minusDays(14)); notices.saveAndFlush(n);
        service.pay(a.getId(),n.getId(),"PAY-1","cashier");
        assertThat(service.balance(a.getId(),LocalDate.now()).getTotal()).isEqualByComparingTo("111");
        var cash=reports.cashReport(LocalDate.now(),LocalDate.now(),a.getBranch().getId());
        assertThat(cash.getSavingsWithdrawalsTotal()).isEqualByComparingTo("10");
        assertThat(cash.expensesTotal()).isZero(); assertThat(cash.net()).isEqualByComparingTo("-10");
        assertThatThrownBy(() -> service.pay(a.getId(),n.getId(),"PAY-2","cashier")).isInstanceOf(BusinessException.class);
        mvc.perform(get("/savings/"+a.getId())).andExpect(status().isOk());
        mvc.perform(get("/reports/monthly.xlsx")).andExpect(status().isOk());
    }
    @Test void wholeBalanceNoticePaysBalanceAtPaymentAndClosesEmptyAccount() {
        var a=funded("full-test");
        var n=service.notice(a.getId(),SavingsNotice.Mode.ALL,null,7,"Whole balance","boss");
        n.setNoticeDate(LocalDate.now().minusDays(7)); notices.saveAndFlush(n);
        var paid=service.pay(a.getId(),n.getId(),"PAY-ALL","cashier");
        assertThat(paid.getAmount()).isEqualByComparingTo("121");
        assertThat(paid.getInterestPart()).isEqualByComparingTo("21");
        assertThat(service.balance(a.getId(),LocalDate.now().plusDays(90)).getTotal()).isZero();
        service.close(a.getId()); assertThat(a.isClosed()).isTrue();
    }
    @Test void unperformedWaterSurveyDepositCanMoveInFullToAnotherProject() {
        var r=person("Survey client"); Client c=clients.register(r,"MANUAL");
        Project from=project(c,AssetType.WATER_SURVEY); Receipt receipt=deposit(from,"SURVEY-DEP");
        ProjectRequest pr=new ProjectRequest(); pr.setAssetType(AssetType.PIGGERY);
        Project to=projects.create(from.getAccount().getId(),pr,"MANUAL");
        DepositAllocationRequest change=new DepositAllocationRequest(); change.setProjectId(to.getId()); change.setReason("Survey not required");
        assertThatThrownBy(() -> allocate.allocate(receipt.getId(),change,"clerk")).hasMessageContaining("not been carried out");
        change.setSurveyNotDone(true); allocate.allocate(receipt.getId(),change,"clerk");
        assertThat(from.getTotalDeposited()).isZero(); assertThat(to.getTotalDeposited()).isEqualByComparingTo("300");
    }
    @Test void unusedSurveyFeeReclassifiesFullReceiptWithoutNewCash() throws Exception {
        Client c=clients.register(person("Survey fee"),"MANUAL"); Project p=project(c,AssetType.PIGGERY);
        ReceiptRequest request=new ReceiptRequest(); request.setType(ReceiptType.OTHER_INCOME); request.setClientId(c.getId());
        request.setAmount(new BigDecimal("20")); request.setReceiptNo("SURVEY-FEE");
        Receipt r=receiptService.record(request);
        assertThatThrownBy(() -> survey.move(r.getId(),p.getId(),false,"No survey","clerk")).hasMessageContaining("Confirm");
        survey.move(r.getId(),p.getId(),true,"Client cancelled unused survey","clerk");
        assertThat(r.getType()).isEqualTo(ReceiptType.ASSET_DEPOSIT); assertThat(p.getTotalDeposited()).isEqualByComparingTo("20");
        assertThat(reports.cashReport(LocalDate.now(),LocalDate.now(),null).incomeTotal()).isZero();
        mvc.perform(get("/receipts/"+r.getId()+"/survey-transfer")).andExpect(status().isOk());
    }
    @Test void correctionsPreserveAuditRestoreProjectAndPreventDuplicateTransfers() {
        var a=funded("correct-test"); var p=project(a.getClient(),AssetType.PIGGERY); var r=deposit(p,"CORRECT-ASSET");
        var first=service.transfer(a.getId(),r.getId(),"Wrong instruction",false,"clerk");
        service.correctToday(a.getId(),first.getId(),"Client corrected instruction","boss");
        assertThat(first.isReversed()).isTrue(); assertThat(r.isTransferredToSavings()).isFalse();
        assertThat(p.getTotalDeposited()).isEqualByComparingTo("300");
        var second=service.transfer(a.getId(),r.getId(),"Confirmed savings",false,"clerk");
        assertThat(second.getId()).isNotEqualTo(first.getId());
        assertThat(service.balance(a.getId(),LocalDate.now()).getTotal()).isEqualByComparingTo("421");
        var cash=service.deposit(a.getId(),new BigDecimal("20"),"CORRECT-CASH",LocalDate.now(),"Cash","clerk");
        service.correctToday(a.getId(),cash.getId(),"Typo","boss");
        assertThat(cash.getReceipt().isReversed()).isTrue();
        assertThat(service.balance(a.getId(),LocalDate.now()).getTotal()).isEqualByComparingTo("421");
    }
    @Test void crossClientFeesStartedProjectsAndTransfersWithoutSurveyConfirmationAreRejected() {
        var a=funded("guards-test"); var other=funded("guards-other");
        Project p=project(a.getClient(),AssetType.WATER_SURVEY); Receipt r=deposit(p,"GUARD-SURVEY");
        assertThatThrownBy(() -> service.transfer(other.getId(),r.getId(),"Wrong client",true,"clerk")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.transfer(a.getId(),r.getId(),"Survey",false,"clerk")).hasMessageContaining("not been carried out");
        p.setStatus(ProjectStatus.APPROVED);
        assertThatThrownBy(() -> service.transfer(a.getId(),r.getId(),"Survey",true,"clerk")).hasMessageContaining("unapproved");
        assertThatThrownBy(() -> service.notice(a.getId(),SavingsNotice.Mode.ALL,null,15,"Decision","boss")).isInstanceOf(BusinessException.class);
    }
}
