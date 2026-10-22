package zw.co.zimfete.afs;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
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

@SpringBootTest(properties="spring.datasource.url=jdbc:h2:mem:project-entrypoints;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc @WithMockUser @Transactional
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class ProjectEntryPointsTest {
 @Autowired MockMvc mvc;
 @Autowired ClientService clientService;
 @Autowired AccountService accountService;
 @Autowired BranchRepository branches;
 @Autowired AssetAccountRepository accounts;
 @Autowired ProjectRepository projects;
 @Autowired ReceiptRepository receipts;
 private Client client(String name) {
  RegistrationRequest req=new RegistrationRequest();req.setFirstName(name);req.setSurname("Moyo");req.setBranchId(branches.findAll().get(0).getId());
  return clientService.register(req,Receipt.SOURCE_MANUAL);
 }
 private AssetAccount open(Client c,String number,String fee) {
  AccountRequest req=new AccountRequest();req.setAccountNo(number);req.setOpeningFeeAmount(new BigDecimal(fee));return accountService.open(c.getId(),req,null,Receipt.SOURCE_MANUAL);
 }
 @Test void emptyAccountGetsBoreholeThenPiggeryAndSurveyWithoutAnotherAccountOrFee() throws Exception {
  Client c=client("Later projects");
  mvc.perform(post("/clients/"+c.getId()+"/open-account").with(csrf()).param("openedDate",LocalDate.now().toString())
    .param("accountNo","LATER-1").param("openingFeeAmount","50").param("openingReceiptNo","OPEN-LATER"))
    .andExpect(status().is3xxRedirection());
  AssetAccount a=accounts.findByClientIdOrderByOpenedDateDesc(c.getId()).get(0);
  assertThat(projects.findByAccountIdOrderByIdAsc(a.getId())).isEmpty();
  mvc.perform(get("/clients/"+c.getId())).andExpect(content().string(org.hamcrest.Matchers.containsString("/accounts/"+a.getId()+"/projects/new")));
  mvc.perform(get("/register?tab=accounts")).andExpect(content().string(org.hamcrest.Matchers.containsString("Add project")));
  mvc.perform(get("/register?tab=projects")).andExpect(content().string(org.hamcrest.Matchers.containsString("/projects/new")));
  mvc.perform(get("/projects/new").param("clientId",c.getId().toString())).andExpect(status().isOk()).andExpect(model().attribute("accounts",org.hamcrest.Matchers.hasSize(1)));
  mvc.perform(get("/projects/new").param("accountId",a.getId().toString())).andExpect(redirectedUrl("/accounts/"+a.getId()+"/projects/new"));
  mvc.perform(get("/accounts/"+a.getId()+"/projects/new")).andExpect(content().string(org.hamcrest.Matchers.containsString("Water survey")));
  String[] types={"BOREHOLE","PIGGERY","WATER_SURVEY"};String[] amounts={"100","50","20"};
  for(int i=0;i<types.length;i++)mvc.perform(post("/accounts/"+a.getId()+"/projects/new").with(csrf())
    .param("assetType",types[i]).param("initialDeposit",amounts[i]).param("depositReceiptNo","DEP-"+types[i]))
    .andExpect(status().is3xxRedirection());
  var ps=projects.findByAccountIdOrderByIdAsc(a.getId());assertThat(ps).hasSize(3);
  assertThat(ps).extracting(Project::getAssetType).containsExactly(AssetType.BOREHOLE,AssetType.PIGGERY,AssetType.WATER_SURVEY);
  for(int i=0;i<ps.size();i++)assertThat(ps.get(i).getTotalDeposited()).isEqualByComparingTo(amounts[i]);
  assertThat(accounts.findByClientIdOrderByOpenedDateDesc(c.getId())).hasSize(1);assertThat(a.getOpeningFeePaid()).isEqualByComparingTo("50");
  assertThat(receipts.findByAccountIdOrderByReceiptDateAscIdAsc(a.getId())).hasSize(4);
  mvc.perform(get("/projects/"+ps.get(0).getId())).andExpect(content().string(org.hamcrest.Matchers.containsString("Add another project")));
 }
 @Test void chooserScopesClientAndAllowsUnpaidAccountsButRejectsClosedAccounts() throws Exception {
  Client c=client("Account chooser");var open=open(c,"UNPAID-CHOOSER","0");var closed=open(c,"CLOSED-CHOOSER","0");accountService.close(closed.getId(),"Not used");
  var other=open(client("Other client"),"OTHER-CHOOSER","0");
  var response=mvc.perform(get("/projects/new").param("clientId",c.getId().toString())).andExpect(status().isOk()).andReturn();
  @SuppressWarnings("unchecked") var offered=(List<AssetAccount>)response.getModelAndView().getModel().get("accounts");
  assertThat(offered).extracting(AssetAccount::getId).containsExactly(open.getId());
  mvc.perform(get("/projects/new").param("accountId",closed.getId().toString())).andExpect(status().isOk()).andExpect(model().attributeExists("error"));
  mvc.perform(get("/projects/new").param("clientId",c.getId().toString()).param("accountId",other.getId().toString())).andExpect(status().isOk()).andExpect(model().attributeExists("error"));
  mvc.perform(post("/accounts/"+closed.getId()+"/projects/new").with(csrf()).param("assetType","WATER_SURVEY"))
    .andExpect(status().isOk()).andExpect(model().attributeExists("error"));assertThat(projects.count()).isZero();
  mvc.perform(post("/accounts/"+open.getId()+"/projects/new").with(csrf()).param("assetType","BOREHOLE"))
    .andExpect(status().is3xxRedirection());assertThat(projects.findByAccountIdOrderByIdAsc(open.getId())).hasSize(1);
 }
 @Test void depositingIntoAccountWithoutProjectShowsShortcutWithoutPostingMoney() throws Exception {
  Client c=client("Deposit later");var a=open(c,"DEPOSIT-LATER","50");
  mvc.perform(post("/receipts/new").with(csrf()).param("lookup",a.getAccountNo()).param("type","ASSET_DEPOSIT")
    .param("amount","35").param("receiptNo","NOT-POSTED").param("receiptDate",LocalDate.now().toString()))
    .andExpect(status().isOk()).andExpect(model().attribute("client",c))
    .andExpect(content().string(org.hamcrest.Matchers.containsString("Add new project")));
  assertThat(projects.findByAccountIdOrderByIdAsc(a.getId())).isEmpty();assertThat(receipts.findByAccountIdOrderByReceiptDateAscIdAsc(a.getId())).hasSize(1);
  mvc.perform(get("/projects/new").param("clientId",c.getId().toString()).param("accountId",a.getId().toString()))
    .andExpect(redirectedUrl("/accounts/"+a.getId()+"/projects/new"));
 }
}
