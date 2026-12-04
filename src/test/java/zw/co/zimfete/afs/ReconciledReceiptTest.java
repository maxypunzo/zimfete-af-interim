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
import zw.co.zimfete.afs.service.*;
@SpringBootTest(properties="spring.datasource.url=jdbc:h2:mem:reconciled;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc @WithMockUser @Transactional
@org.springframework.test.annotation.DirtiesContext(classMode=org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class ReconciledReceiptTest {
 @Autowired BranchRepository branches;
 @Autowired ReceiptRepository receipts;
 @Autowired ReceiptPaymentRepository payments;
 @Autowired ExcelExportService exporter;
 @Autowired ReportService reports;
 @Autowired org.springframework.test.web.servlet.MockMvc mvc;
 @Test void unresolvedOwnerAndProjectPreserveCashAndRecordedPayer() throws Exception {
  var branch=branches.findAll().get(0);
  var payment=payments.save(new ReceiptPayment(branch,"HIST-1",new BigDecimal("35")));
  Receipt r=new Receipt();r.setPayment(payment);r.setBranch(branch);r.setReceiptNo("HIST-1");
  r.setReceiptDate(LocalDate.now());r.setType(ReceiptType.ASSET_DEPOSIT);r.setAmount(new BigDecimal("35"));
  r.setRecordedPayer("Mrs Historical Payer");r.setSource(Receipt.SOURCE_RECONCILED);
  r.setDescription("Cash matched; account and project allocation pending");receipts.saveAndFlush(r);
  assertThat(r.getPayerName()).isEqualTo("Mrs Historical Payer");
  assertThat(r.getSourceLabel()).isEqualTo("Matched historical receipt");
  var report=reports.cashReport(LocalDate.now(),LocalDate.now(),branch.getId());
  assertThat(report.receiptsTotal()).isEqualByComparingTo("35");
  assertThat(report.byPaymentMethod().get("Not recorded")).isEqualByComparingTo("35");
  mvc.perform(get("/register?tab=deposits&view=receipts")).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("Allocation pending")));
  mvc.perform(get("/receipts/"+r.getId())).andExpect(status().isOk());
  try(var wb=new XSSFWorkbook(new ByteArrayInputStream(exporter.masterRegister(LocalDate.now())))) {
   assertThat(wb.getSheet("Deposits").getRow(1).getCell(6).getStringCellValue()).isEqualTo("Allocation pending");
   var all=wb.getSheet("All receipts");
   assertThat(all.getRow(1).getCell(17).getStringCellValue()).isEqualTo("Mrs Historical Payer");
   assertThat(all.getRow(1).getCell(18).getStringCellValue()).contains("allocation pending");
  }
 }
 @Autowired ClientRepository clientRepository;
 @Autowired AssetAccountRepository accountRepository;
 @Autowired ProjectRepository projectRepository;
 @Autowired ProjectService projectService;
 @Test void historyNeedsEvidenceBeforeReturningToSavings() {
  var c=new Client();c.setFirstName("History");c.setClientNo("HISTORY-1");c.setBranch(branches.findAll().get(0));clientRepository.saveAndFlush(c);
  var a=new AssetAccount();a.setClient(c);a.setBranch(c.getBranch());accountRepository.saveAndFlush(a);
  var p=new Project();p.setAccount(a);p.setAssetDescription("Borehole request");p.setStatus(ProjectStatus.HISTORY_REVIEW);projectRepository.saveAndFlush(p);
  assertThatThrownBy(()->projectService.confirmHistoricalSaving(p.getId()," ")).isInstanceOf(BusinessException.class);
  assertThat(p.getStatus()).isEqualTo(ProjectStatus.HISTORY_REVIEW);
  projectService.confirmHistoricalSaving(p.getId(),"Original book and applicant confirm no disbursement");
  assertThat(p.getStatus()).isEqualTo(ProjectStatus.SAVING);assertThat(p.getLoanPrincipal()).isNull();
  assertThat(p.getNotes()).contains("History reviewed", "no funds disbursed");
 }
 @Test void recordedPayerCanDifferFromBeneficiary() {
  Client c=new Client();c.setFirstName("Mainess");c.setSurname("Kambona");
  Receipt r=new Receipt();r.setClient(c);assertThat(r.getPayerName()).isEqualTo("Mainess Kambona");
  r.setRecordedPayer("Mr Kambona");assertThat(r.getPayerName()).isEqualTo("Mr Kambona");
 }
}
