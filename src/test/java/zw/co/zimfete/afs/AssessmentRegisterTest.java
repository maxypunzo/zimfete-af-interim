package zw.co.zimfete.afs;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.transaction.annotation.Transactional;
import zw.co.zimfete.afs.domain.*;
import zw.co.zimfete.afs.repo.*;
import zw.co.zimfete.afs.service.*;

@SpringBootTest
@AutoConfigureMockMvc
@WithMockUser
@Transactional
class AssessmentRegisterTest {
    @Autowired org.springframework.test.web.servlet.MockMvc mvc;
    @Autowired ClientService clients;
    @Autowired AccountService accounts;
    @Autowired ProjectService projects;
    @Autowired ReceiptService receipts;
    @Autowired BranchRepository branches;
    @Autowired AssessmentRegisterService register;
    @Autowired ProjectRepository projectRepository;

    private AssetAccount account(String branchCode) {
        RegistrationRequest r = new RegistrationRequest(); r.setFirstName("Assessment client");
        r.setBranchId(branches.findByCode(branchCode).orElseThrow().getId());
        Client c = clients.register(r, "MANUAL");
        AccountRequest a = new AccountRequest(); a.setOpeningFeeAmount(new BigDecimal("50"));
        return accounts.open(c.getId(), a, null, "MANUAL");
    }
    private Project project(AssetAccount a, AssetType type, String cost) {
        ProjectRequest p = new ProjectRequest(); p.setAssetType(type);
        if (cost != null) p.setQuotationCost(new BigDecimal(cost));
        return projects.create(a.getId(), p, "MANUAL");
    }
    private Receipt deposit(Project p, String no, String amount, LocalDate date) {
        ReceiptRequest r = new ReceiptRequest(); r.setProjectId(p.getId()); r.setType(ReceiptType.ASSET_DEPOSIT);
        r.setReceiptNo(no); r.setAmount(new BigDecimal(amount)); r.setReceiptDate(date);
        return receipts.record(r);
    }

    @Test void sumsAllReceiptsPerProjectAndFiltersBranchAssetAndAssessment() throws Exception {
        AssetAccount a = account("MRE");
        Project p = project(a, AssetType.BOREHOLE, "1000");
        deposit(p,"ASSESS-1","100",LocalDate.now().minusMonths(2));
        deposit(p,"ASSESS-2","200",LocalDate.now());
        Receipt reversed = deposit(p,"ASSESS-3","100",LocalDate.now());
        receipts.reverse(reversed.getId(),"Wrong entry");
        Project second = project(a, AssetType.SOLAR,"1000");
        deposit(second,"ASSESS-4","299.99",LocalDate.now());
        Project other = project(account("GMZ"), AssetType.BOREHOLE,"1000");
        deposit(other,"ASSESS-5","500",LocalDate.now());
        var rows = register.rows(a.getBranch().getId(),null,"all");
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).project().getId()).isEqualTo(p.getId());
        assertThat(rows.get(0).deposited()).isEqualByComparingTo("300");
        assertThat(rows.get(0).percent()).isEqualByComparingTo("30");
        assertThat(rows.get(0).eligible()).isTrue();
        assertThat(p.getStatus()).isEqualTo(ProjectStatus.SAVING);
        assertThat(p.isThresholdReached()).isFalse(); // Existing 50% threshold is unchanged.
        assertThat(register.rows(a.getBranch().getId(),null,"ready")).hasSize(1);
        assertThat(register.rows(a.getBranch().getId(),null,"below")).hasSize(1);
        assertThat(register.rows(a.getBranch().getId(),AssetType.SOLAR,"ready")).isEmpty();
        var result=mvc.perform(get("/register").param("tab","deposits").param("branchId",a.getBranch().getId().toString())
                        .param("assessment","ready").param("from",LocalDate.now().toString()))
                .andExpect(status().isOk()).andExpect(model().attribute("assessmentCount",1L))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("30.00%")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("name=\"branchId\"")))
                .andReturn();
        @SuppressWarnings("unchecked")
        var shown=(List<AssessmentRegisterService.Row>)result.getModelAndView().getModel().get("depositRows");
        String html = result.getResponse().getContentAsString();
        assertThat(html.split("name=\"branchId\"", -1)).hasSize(2); // Exactly one branch control.
        var form = java.util.regex.Pattern.compile("<form[^>]*action=\"/register\"[\\s\\S]*?</form>").matcher(html);
        assertThat(form.find()).isTrue();
        assertThat(form.group().split("<form", -1)).hasSize(2); // No nested form.
        assertThat(form.find()).isFalse();
        assertThat(shown).hasSize(1);
        assertThat(shown.get(0).deposited()).isEqualByComparingTo("300"); // Not just today's $200.
        mvc.perform(get("/register").param("tab","deposits").param("view","receipts")
                        .param("branchId",a.getBranch().getId().toString()).param("from",LocalDate.now().toString()))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("ASSESS-2")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("ASSESS-1"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("ASSESS-3"))));
    }

    @Test void emptyReadySelectionExplainsHistoricalAndMissingQuoteProjects() throws Exception {
        AssetAccount a = account("MRE");
        Project historical = project(a, AssetType.BOREHOLE,"1000");
        deposit(historical,"HISTORY-ASSESS","500",LocalDate.now());
        historical.setStatus(ProjectStatus.HISTORY_REVIEW); projectRepository.saveAndFlush(historical);
        Project unquoted = project(a, AssetType.PIGGERY,null);
        deposit(unquoted,"UNQUOTED-ASSESS","100",LocalDate.now());
        mvc.perform(get("/register").param("tab","deposits").param("branchId",a.getBranch().getId().toString()).param("assessment","ready"))
                .andExpect(status().isOk()).andExpect(model().attribute("branchProjectCount",2))
                .andExpect(model().attribute("branchReadyCount",0L)).andExpect(model().attribute("branchHistoryCount",1L))
                .andExpect(model().attribute("branchMissingCount",1L))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Show all projects with deposits")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("saving/loan history is confirmed")));
        assertThat(register.rows(a.getBranch().getId(),null,"history")).extracting(r -> r.project().getId()).containsExactly(historical.getId());
        assertThat(register.rows(a.getBranch().getId(),null,"all")).hasSize(2);
    }

    @Test void exactThresholdDoesNotRoundUpAndMissingQuotesNeverQualify() {
        Project p = new Project(); AssetAccount a = new AssetAccount(); p.setAccount(a);
        p.setQuotationCost(new BigDecimal("100.01")); p.setTotalDeposited(new BigDecimal("30"));
        var row=AssessmentRegisterService.Row.from(p);
        assertThat(row.eligible()).isFalse();
        assertThat(row.assessmentTarget()).isEqualByComparingTo("30.01");
        assertThat(row.shortfall()).isEqualByComparingTo("0.01");
        assertThat(row.percent()).isEqualByComparingTo("29.99");
        p.setTotalDeposited(new BigDecimal("30.01"));
        assertThat(AssessmentRegisterService.Row.from(p).eligible()).isTrue();
        for (BigDecimal cost : new BigDecimal[]{null,BigDecimal.ZERO}) {
            p.setQuotationCost(cost); row=AssessmentRegisterService.Row.from(p);
            assertThat(row.eligible()).isFalse(); assertThat(row.percent()).isNull();
            assertThat(row.assessmentStatus()).isEqualTo("Quotation needed");
        }
    }

    @Test void approvedStartedCancelledClosedAndHistoricalProjectsAreNotAssessmentCandidates() {
        Project p=new Project(); AssetAccount a=new AssetAccount(); p.setAccount(a);
        p.setQuotationCost(new BigDecimal("1000")); p.setTotalDeposited(new BigDecimal("500"));
        for (ProjectStatus state : new ProjectStatus[]{ProjectStatus.APPROVED,ProjectStatus.IN_PROGRESS,
                ProjectStatus.CANCELLED,ProjectStatus.COMPLETED,ProjectStatus.HISTORY_REVIEW}) {
            p.setStatus(state); assertThat(AssessmentRegisterService.Row.from(p).eligible()).isFalse();
        }
        p.setStatus(ProjectStatus.SAVING); a.setClosed(true);
        assertThat(AssessmentRegisterService.Row.from(p).eligible()).isFalse();
        a.setClosed(false); p.setLoanPrincipal(BigDecimal.ONE);
        assertThat(AssessmentRegisterService.Row.from(p).eligible()).isFalse();
    }
}
