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

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:afs-split;DB_CLOSE_DELAY=-1", "afs.legacy-upgrade.enabled=true"})
@org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
@org.springframework.security.test.context.support.WithMockUser
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@Transactional
class SplitReceiptTest {
    @Autowired org.springframework.test.web.servlet.MockMvc mvc;
    @Autowired ExcelExportService exporter;
    @Autowired ExcelImportService importer;
    @Autowired zw.co.zimfete.afs.config.ReceiptPaymentUpgrade upgrade;
    @Autowired ClientService clients;
    @Autowired AccountService accounts;
    @Autowired ProjectService projects;
    @Autowired ReceiptService service;
    @Autowired ReportService reports;
    @Autowired BranchRepository branches;
    @Autowired ReceiptRepository receipts;
    @Autowired ReceiptPaymentRepository payments;
    @Autowired AssetAccountRepository accountRepository;
    @Autowired ReceiptAllocationService allocation;
    @Autowired ReceiptAllocationChangeRepository allocationChanges;

    @Test
    void registersNewMemberAndSplitsTheirFirstPhysicalReceiptInOneSave() throws Exception {
        Branch branch = branches.findByCode("MRE").orElseThrow();
        long before = payments.count();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/clients/new")
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                .param("branchId", branch.getId().toString()).param("firstName", "New split member")
                .param("category", "DESCENDANT").param("joinSacco", "true")
                .param("membership.payJoiningFee", "true").param("membership.subsMonths", "1")
                .param("membership.joiningReceiptNo", "0011").param("membership.splitReceiptTotal", "11"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern("/clients/*"));
        var lines = receipts.findByBranchIdAndReceiptNoIgnoreCaseOrderByIdAsc(branch.getId(), "0011");
        assertThat(payments.count()).isEqualTo(before + 1);
        assertThat(lines).extracting(Receipt::getType).containsExactly(ReceiptType.JOINING_FEE, ReceiptType.SUBSCRIPTION);
        assertThat(lines.get(0).getAmount()).isEqualByComparingTo("10");
        assertThat(lines.get(1).getAmount()).isEqualByComparingTo("1");
        assertThat(lines.get(1).getMonths()).isEqualTo(1);
        assertThat(lines.get(0).getPayment()).isSameAs(lines.get(1).getPayment());
        assertThat(lines.get(0).getPaymentTotal()).isEqualByComparingTo("11");
        assertThat(lines.get(0).getClient().isSaccoMember()).isTrue();
        assertThat(lines.get(0).getClient().isJoiningFeePaid()).isTrue();
    }

    @Test
    void recordsJoiningFeeAndSubscriptionOnOnePhysicalReceipt() throws Exception {
        RegistrationRequest person = new RegistrationRequest();
        person.setFirstName("Membership split payer");
        person.setBranchId(branches.findByCode("MRE").orElseThrow().getId());
        person.setCategory(MemberCategory.DESCENDANT);
        person.setJoinSacco(true);
        person.getMembership().setPayJoiningFee(false);
        person.getMembership().setSubsMonths(0);
        Client member = clients.register(person, "MANUAL");
        long before = payments.count();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/receipts/new")
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                .param("clientId", member.getId().toString()).param("type", "JOINING_FEE")
                .param("amount", "11").param("receiptNo", "MEM-SPLIT-0001")
                .param("joiningAllocation", "10").param("subscriptionAllocation", "1"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern("/receipts/*"));
        var lines = receipts.findByBranchIdAndReceiptNoIgnoreCaseOrderByIdAsc(member.getBranch().getId(), "MEM-SPLIT-0001");
        assertThat(payments.count()).isEqualTo(before + 1);
        assertThat(lines).extracting(Receipt::getType).containsExactly(ReceiptType.JOINING_FEE, ReceiptType.SUBSCRIPTION);
        assertThat(lines.get(0).getAmount()).isEqualByComparingTo("10");
        assertThat(lines.get(1).getAmount()).isEqualByComparingTo("1");
        assertThat(lines.get(1).getMonths()).isEqualTo(1);
        assertThat(lines.get(0).getPaymentTotal()).isEqualByComparingTo("11");
        assertThat(lines.get(0).getPayment()).isSameAs(lines.get(1).getPayment());
        assertThat(member.isJoiningFeePaid()).isTrue();
        assertThat(member.getSubsPaidUntil()).isNotNull();
        service.reverse(lines.get(1).getId(), "Test reversal");
        assertThat(lines).allMatch(Receipt::isReversed);
        assertThat(member.isJoiningFeePaid()).isFalse();
    }

    @Test
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void movesOnlySplitDepositAndRejectsWrongOwnerAndFees() {
        AssetAccount a = account("45");
        Project from = project(a);
        ProjectRequest targetRequest = new ProjectRequest(); targetRequest.setAssetType(AssetType.PIGGERY);
        Project to = projects.create(a.getId(), targetRequest, "MANUAL");
        Receipt header = service.record(split(a, from));
        Receipt deposit = header.getAllocations().stream().filter(r -> r.getType() == ReceiptType.ASSET_DEPOSIT).findFirst().orElseThrow();
        Receipt fee = header.getAllocations().stream().filter(r -> r.getType() == ReceiptType.ACCOUNT_OPENING).findFirst().orElseThrow();
        DepositAllocationRequest request = new DepositAllocationRequest(); request.setReason("Client chose piggery");
        request.setProjectId(project(account("0")).getId());
        assertThatThrownBy(() -> allocation.allocate(deposit.getId(), request, "clerk")).hasMessageContaining("same account");
        request.setProjectId(to.getId());
        long receiptCount = receipts.count(), paymentCount = payments.count();
        allocation.allocate(deposit.getId(), request, "clerk");
        assertThat(projects.get(from.getId()).getTotalDeposited()).isEqualByComparingTo("0");
        assertThat(projects.get(to.getId()).getTotalDeposited()).isEqualByComparingTo("30");
        assertThat(accounts.get(a.getId()).getOpeningFeePaid()).isEqualByComparingTo("50");
        assertThat(receipts.findById(deposit.getId()).orElseThrow().getPaymentTotal()).isEqualByComparingTo("35");
        assertThat(receipts.count()).isEqualTo(receiptCount); assertThat(payments.count()).isEqualTo(paymentCount);
        assertThat(allocationChanges.findByReceiptIdOrderByIdDesc(deposit.getId())).hasSize(1);
        assertThatThrownBy(() -> allocation.allocate(fee.getId(), request, "clerk")).hasMessageContaining("Only a non-reversed deposit");
        service.reverse(deposit.getId(), "Client refunded");
        assertThatThrownBy(() -> allocation.allocate(deposit.getId(), request, "clerk")).hasMessageContaining("Only a non-reversed deposit");
    }

    private AssetAccount account(String fee) {
        RegistrationRequest person = new RegistrationRequest();
        person.setFirstName("Split payer");
        person.setBranchId(branches.findByCode("MRE").orElseThrow().getId());
        Client client = clients.register(person, "MANUAL");
        AccountRequest request = new AccountRequest();
        request.setOpeningFeeAmount(new BigDecimal(fee));
        request.setOpenedDate(LocalDate.now().minusDays(1));
        return accounts.open(client.getId(), request, null, "MANUAL");
    }
    private Project project(AssetAccount account) {
        ProjectRequest request = new ProjectRequest();
        request.setAssetType(AssetType.BOREHOLE);
        request.setQuotationCost(new BigDecimal("60"));
        return projects.create(account.getId(), request, "MANUAL");
    }
    private ReceiptRequest split(AssetAccount account, Project project) {
        ReceiptRequest request = new ReceiptRequest();
        request.setAccountId(account.getId());
        request.setProjectId(project.getId());
        request.setType(ReceiptType.ACCOUNT_OPENING);
        request.setReceiptNo("000035");
        request.setAmount(new BigDecimal("35"));
        request.setOpeningAllocation(new BigDecimal("5"));
        request.setDepositAllocation(new BigDecimal("30"));
        return request;
    }
    @Test void splitActivatesOriginalAccountAndCountsCashOnceAndReversesTogether() throws Exception {
        AssetAccount account = account("45");
        Project project = project(account);
        project(account); // The deposit must go to the explicitly selected project.
        Receipt receipt = service.record(split(account, project));
        assertThat(receipt.getReceiptNo()).isEqualTo("000035");
        assertThat(receipt.getAllocations()).hasSize(2);
        assertThat(receipt.getPaymentTotal()).isEqualByComparingTo("35");
        assertThat(account.isActive()).isTrue();
        assertThat(project.getTotalDeposited()).isEqualByComparingTo("30");
        assertThat(project.getStatus()).isEqualTo(ProjectStatus.THRESHOLD_MET);
        assertThat(accountRepository.findByClientIdOrderByOpenedDateDesc(account.getClient().getId())).hasSize(1);
        var report = reports.cashReport(LocalDate.now(), LocalDate.now(), account.getBranch().getId());
        assertThat(report.receiptsTotal()).isEqualByComparingTo("35");
        assertThat(report.incomeTotal()).isEqualByComparingTo("5");
        assertThat(report.getDeposits()).isEqualByComparingTo("30");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/receipts/" + receipt.getId()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(org.hamcrest.Matchers.containsString("USD 35.00")));
        assertThat(reports.monthly(java.time.YearMonth.now(), account.getBranch().getId()).days().stream()
                .filter(row -> row.date().equals(LocalDate.now())).findFirst().orElseThrow().receipts()).isEqualByComparingTo("35");
        service.reverse(receipt.getAllocations().get(1).getId(), "Wrong payment");
        assertThat(receipt.getAllocations()).allMatch(Receipt::isReversed);
        assertThat(account.getOpeningFeeBalance()).isEqualByComparingTo("5");
        assertThat(account.getActivatedDate()).isNull();
        assertThat(project.getTotalDeposited()).isEqualByComparingTo("0");
        assertThat(reports.cashReport(LocalDate.now(), LocalDate.now(), null).receiptsTotal()).isEqualByComparingTo("0");
        Receipt replacement = service.record(split(account, project));
        assertThat(replacement.getPayment().getId()).isNotEqualTo(receipt.getPayment().getId());
        assertThat(receipt.getAllocations()).allMatch(Receipt::isReversed);
        assertThat(replacement.getAllocations()).hasSize(2).noneMatch(Receipt::isReversed);
        assertThat(account.getOpeningFeePaid()).isEqualByComparingTo("50");
        assertThat(project.getTotalDeposited()).isEqualByComparingTo("30");
        assertThat(reports.cashReport(LocalDate.now(), LocalDate.now(), null).receiptsTotal()).isEqualByComparingTo("35");
        assertThatThrownBy(() -> service.record(split(account, project))).isInstanceOf(BusinessException.class);
    }
    @Test void cancelledMurewaSplitCanBeReenteredAsFullDepositWithoutChangingAudit() throws Exception {
        RegistrationRequest person = new RegistrationRequest();
        person.setFirstName("mp");
        person.setBranchId(branches.findByCode("MRE").orElseThrow().getId());
        Client client = clients.register(person, "MANUAL");
        AccountRequest opening = new AccountRequest();
        opening.setOpeningFeeAmount(new BigDecimal("40"));
        opening.setOpeningReceiptNo("0000");
        AssetAccount account = accounts.open(client.getId(), opening, null, "MANUAL");
        Project project = project(account);
        ReceiptRequest split = split(account, project);
        split.setReceiptNo("0001");
        split.setAmount(new BigDecimal("50"));
        split.setOpeningAllocation(new BigDecimal("10"));
        split.setDepositAllocation(new BigDecimal("40"));
        Receipt mistaken = service.record(split);
        post(account, project, "0003", ReceiptType.ASSET_DEPOSIT, "50");
        service.reverse(mistaken.getAllocations().get(1).getId(), "Opening balance paid on receipt 2601");
        post(account, project, "2601", ReceiptType.ACCOUNT_OPENING, "10");
        Receipt corrected = post(account, project, "0001", ReceiptType.ASSET_DEPOSIT, "50");

        assertThat(corrected.getPayment().getId()).isNotEqualTo(mistaken.getPayment().getId());
        assertThat(mistaken.getReceiptNo()).isEqualTo("0001");
        assertThat(mistaken.getAllocations()).hasSize(2).allMatch(Receipt::isReversed);
        assertThat(mistaken.getAllocations()).extracting(Receipt::getAmount)
                .usingComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .containsExactly(new BigDecimal("10"), new BigDecimal("40"));
        assertThat(mistaken.getPaymentTotal()).isEqualByComparingTo("50");
        assertThat(mistaken.getDescription()).contains("REVERSED:", "2601");
        assertThat(corrected.getAllocations()).hasSize(1).noneMatch(Receipt::isReversed);
        assertThat(accounts.get(account.getId()).getOpeningFeePaid()).isEqualByComparingTo("50");
        assertThat(projects.get(project.getId()).getTotalDeposited()).isEqualByComparingTo("100");
        assertThat(reports.cashReport(LocalDate.now(), LocalDate.now(), account.getBranch().getId()).receiptsTotal())
                .isEqualByComparingTo("150");
        // Cancelling an old entry again cannot affect its replacement.
        service.reverse(mistaken.getId(), "Already cancelled");
        assertThat(corrected.isReversed()).isFalse();
        assertThatThrownBy(() -> post(account, project, " 0001 ", ReceiptType.ASSET_DEPOSIT, "50"))
                .hasMessageContaining("already exists");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/receipts/" + corrected.getId()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(
                        org.hamcrest.Matchers.containsString("USD 50.00")));
        // Repeated corrections must keep separate, independently auditable payment records.
        service.reverse(corrected.getId(), "Correct again");
        Receipt latest = post(account, project, "0001", ReceiptType.ASSET_DEPOSIT, "50");
        assertThat(latest.getPayment().getId()).isNotEqualTo(corrected.getPayment().getId());
        assertThat(projects.get(project.getId()).getTotalDeposited()).isEqualByComparingTo("100");
    }

    @Test void partiallyReversedSplitAndSupersededHeadersStillReserveTheirNumbers() {
        AssetAccount account = account("45");
        Project project = project(account);
        Receipt split = service.record(split(account, project));
        split.setReversed(true);
        receipts.flush();
        assertThatThrownBy(() -> post(account, project, "000035", ReceiptType.ASSET_DEPOSIT, "35"))
                .hasMessageContaining("already exists");
        ReceiptPayment retired = payments.saveAndFlush(new ReceiptPayment(account.getBranch(), "RETIRED", BigDecimal.ONE));
        retired.supersedeWith(split.getPayment(), "Number corrected elsewhere");
        assertThatThrownBy(() -> post(account, project, "RETIRED", ReceiptType.ASSET_DEPOSIT, "35"))
                .hasMessageContaining("already exists");
    }

    private Receipt post(AssetAccount account, Project project, String number, ReceiptType type, String amount) {
        ReceiptRequest request = new ReceiptRequest();
        request.setAccountId(account.getId());
        if (type.needsProject()) request.setProjectId(project.getId());
        request.setReceiptNo(number);
        request.setType(type);
        request.setAmount(new BigDecimal(amount));
        return service.record(request);
    }

    @Test void rejectsMismatchOverpaymentAndCrossAccountProject() {
        AssetAccount account = account("45");
        Project project = project(account);
        ReceiptRequest request = split(account, project);
        request.setAmount(new BigDecimal("36"));
        assertThatThrownBy(() -> service.record(request)).hasMessageContaining("equal");
        request.setAmount(new BigDecimal("35"));
        request.setOpeningAllocation(new BigDecimal("6"));
        request.setDepositAllocation(new BigDecimal("29"));
        assertThatThrownBy(() -> service.record(request)).hasMessageContaining("Only $5");
        ReceiptRequest wrongProject = split(account, project(account("0")));
        assertThatThrownBy(() -> service.record(wrongProject)).hasMessageContaining("does not belong");
    }

    @Test void rejectsMissingProjectAndNonPositiveOrOverPreciseSplitAmounts() {
        AssetAccount account = account("45");
        ReceiptRequest request = split(account, project(account));
        request.setProjectId(null);
        assertThatThrownBy(() -> service.record(request)).hasMessageContaining("Choose the existing account and the project");
        request.setDepositAllocation(BigDecimal.ZERO);
        assertThatThrownBy(() -> service.record(request)).hasMessageContaining("positive");
        request.setProjectId(project(account).getId());
        request.setOpeningAllocation(new BigDecimal("4.999"));
        request.setDepositAllocation(new BigDecimal("30.001"));
        assertThatThrownBy(() -> service.record(request)).hasMessageContaining("two decimal places");
    }

    @Test void uncheckedAccountCannotSilentlyDiscardPaymentAndNumberOnlyRegistrationFails() {
        RegistrationRequest request = new RegistrationRequest();
        request.setFirstName("Ignored payment");
        request.setBranchId(branches.findByCode("MRE").orElseThrow().getId());
        request.getProject().setDepositReceiptNo("000001");
        assertThatThrownBy(() -> clients.register(request, "MANUAL")).hasMessageContaining("Select Open");
        request.setOpenAccount(true);
        request.getAccount().setOpeningFeeAmount(BigDecimal.ZERO);
        assertThatThrownBy(() -> clients.register(request, "MANUAL")).hasMessageContaining("deposit amount");
    }
    @Test void opensWithoutPaymentAndRejectsReceiptNumberWithoutDeposit() {
        AssetAccount account = account("0");
        assertThat(account.getAccountNo()).isNotBlank();
        assertThat(account.isActive()).isFalse();
        assertThat(receipts.findByAccountIdOrderByReceiptDateAscIdAsc(account.getId())).isEmpty();
        ProjectRequest request = new ProjectRequest();
        request.setDepositReceiptNo("0001");
        assertThat(request.isEmpty()).isFalse();
        assertThatThrownBy(() -> projects.create(account.getId(), request, "MANUAL")).hasMessageContaining("deposit amount");
    }

    @Test void migrationPreservesReceiptIdNumberAndHistoryAndIsRepeatable() {
        Receipt legacy = new Receipt();
        legacy.setBranch(branches.findByCode("MRE").orElseThrow());
        legacy.setReceiptNo("000009");
        legacy.setReceiptDate(LocalDate.now().minusYears(1));
        legacy.setType(ReceiptType.OTHER_INCOME);
        legacy.setAmount(new BigDecimal("12"));
        legacy.setDescription("Original audit");
        legacy.setCapturedBy("Historical clerk");
        legacy.setReversed(true);
        receipts.saveAndFlush(legacy);
        Long id = legacy.getId();
        upgrade.run(null);
        long count = payments.count();
        upgrade.run(null);
        assertThat(payments.count()).isEqualTo(count);
        assertThat(legacy.getId()).isEqualTo(id);
        assertThat(legacy.getReceiptNo()).isEqualTo("000009");
        assertThat(legacy.getDescription()).isEqualTo("Original audit");
        assertThat(legacy.isReversed()).isTrue();
        assertThat(legacy.getPaymentTotal()).isEqualByComparingTo("12");
    }

    @Test
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void invalidSecondAllocationRollsBackHeaderFirstAllocationAndActivation() {
        AssetAccount account = account("45");
        Project project = project(account);
        projects.cancel(project.getId(), "Cancelled project");
        long receiptCount = receipts.count();
        long paymentCount = payments.count();
        assertThatThrownBy(() -> service.record(split(account, project))).hasMessageContaining("cancelled");
        assertThat(receipts.count()).isEqualTo(receiptCount);
        assertThat(payments.count()).isEqualTo(paymentCount);
        assertThat(accounts.get(account.getId()).getOpeningFeeBalance()).isEqualByComparingTo("5");
    }

    @Test void districtSplitPaymentImportsOnceAndWorkbookSummaryCountsThirtyFive() throws Exception {
        AssetAccount account = account("45");
        Project project = project(account);
        byte[] bytes;
        try (var wb = org.apache.poi.ss.usermodel.WorkbookFactory.create(new java.io.ByteArrayInputStream(exporter.districtReturnTemplate(account.getBranch().getId())))) {
            var row = wb.getSheet("Receipts").getRow(1);
            row.getCell(0).setCellValue(LocalDate.now());
            row.getCell(1).setCellValue("000035");
            row.createCell(2).setCellValue("ACCOUNT_OPENING");
            row.createCell(12).setCellValue(account.getAccountNo());
            row.getCell(17).setCellValue(35);
            row.getCell(22).setCellValue(5);
            row.getCell(23).setCellValue(30);
            row.createCell(24).setCellValue(project.getId());
            var summary = wb.getSheet("Summary");
            var evaluator = wb.getCreationHelper().createFormulaEvaluator();
            evaluator.evaluateAll();
            for (var summaryRow : summary) {
                if (summaryRow.getCell(0) != null && "TOTAL RECEIVED".equals(summaryRow.getCell(0).getStringCellValue()))
                    assertThat(summaryRow.getCell(2).getNumericCellValue()).isEqualTo(35);
            }
            var output = new java.io.ByteArrayOutputStream();
            wb.write(output);
            bytes = output.toByteArray();
        }
        var result = importer.importReturn(new java.io.ByteArrayInputStream(bytes), account.getBranch().getId());
        assertThat(result.getPosted()).as(result.rows().toString()).isEqualTo(1);
        assertThat(importer.importReturn(new java.io.ByteArrayInputStream(bytes), account.getBranch().getId()).getSkipped()).isEqualTo(1);
        assertThat(reports.cashReport(LocalDate.now(), LocalDate.now(), null).receiptsTotal()).isEqualByComparingTo("35");
    }
}
