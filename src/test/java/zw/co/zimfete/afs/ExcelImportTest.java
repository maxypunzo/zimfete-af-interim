package zw.co.zimfete.afs;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.util.List;
import org.apache.poi.ss.usermodel.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.annotation.DirtiesContext;
import zw.co.zimfete.afs.domain.*;
import zw.co.zimfete.afs.repo.*;
import zw.co.zimfete.afs.service.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:district-import-test;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@WithMockUser
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ExcelImportTest {
    @Autowired ExcelExportService export;
    @Autowired ExcelImportService importer;
    @Autowired BranchRepository branches;
    @Autowired AssetAccountRepository accounts;
    @Autowired ProjectRepository projects;
    @Autowired ClientRepository clients;
    @Autowired ReceiptRepository receipts;
    @Autowired ReceiptAllocationService allocation;
    @Autowired ReceiptAllocationChangeRepository changes;
    @Autowired MockMvc mvc;

    @Test
    void acceptsClerksFirstNameTypoAndProfileHeadings() throws Exception {
        Branch branch = branches.findByCode("MTK").orElseThrow();
        byte[] filled;
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(export.districtReturnTemplate(branch.getId())))) {
            Sheet sheet = wb.getSheet("Receipts");
            Row header = sheet.getRow(0);
            header.getCell(3).setCellValue("Fisrt name ");
            header.getCell(6).setCellValue("contact");
            header.getCell(10).setCellValue("District /location");
            header.getCell(20).setCellValue("AFC name ");
            row(sheet, 1, LocalDate.now().toString(), "MTK-HEADER-TEST", "JOINING_FEE", "Header", "Testpayer",
                    null, "0772000000", "Female", "Test village", "3", "Mutoko District", "WAR_COLLABORATOR",
                    null, null, null, null, null, 10, null, "Cash", "Test clerk");
            ByteArrayOutputStream out = new ByteArrayOutputStream(); wb.write(out); filled = out.toByteArray();
        }
        var result = importer.importReturn(new ByteArrayInputStream(filled), branch.getId());
        assertThat(result.getPosted()).as(result.rows().toString()).isEqualTo(1);
        Client client = clients.findByBranchAndFullName(branch.getId(), "Header Testpayer").get(0);
        assertThat(client.getPhone()).isEqualTo("0772000000");
        assertThat(client.getDistrict()).isEqualTo("Mutoko District");
        assertThat(client.isJoiningFeePaid()).isTrue();
        assertThat(receipts.findByBranchIdAndReceiptNoIgnoreCaseOrderByIdAsc(branch.getId(), "MTK-HEADER-TEST").get(0).getCapturedBy()).isEqualTo("Test clerk");
        assertThat(importer.importReturn(new ByteArrayInputStream(filled), branch.getId()).getSkipped()).isEqualTo(1);
    }

    @Test
    void createsSeparateProjectsAndMovesSavingsWithoutDuplicatingCash() throws Exception {
        Branch branch = branches.findByCode("MDZ").orElseThrow();
        byte[] filled;
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(export.districtReturnTemplate(branch.getId())))) {
            Sheet sheet = wb.getSheet("Receipts");
            String[] types = {"ACCOUNT_OPENING", "ASSET_DEPOSIT", "ASSET_DEPOSIT", "ASSET_DEPOSIT"};
            String[] assets = {null, "WATER_SURVEY", "PIGGERY", "BOREHOLE"};
            int[] amounts = {50, 20, 100, 700};
            for (int i = 0; i < 4; i++) {
                row(sheet, i + 1, LocalDate.now().toString(), "000" + (i + 1), types[i], "MP", "Importtest",
                        null, null, null, null, null, null, null, null, assets[i], null,
                        i == 3 ? Integer.valueOf(1400) : i == 2 ? Integer.valueOf(1600) : null, null, amounts[i]);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(); wb.write(out); filled = out.toByteArray();
        }
        var result = importer.importReturn(new ByteArrayInputStream(filled), branch.getId());
        assertThat(result.getPosted()).as(result.rows().toString()).isEqualTo(4);
        Client client = clients.findByBranchAndFullName(branch.getId(), "MP Importtest").get(0);
        var clientAccounts = accounts.findByClientIdOrderByOpenedDateDesc(client.getId());
        assertThat(clientAccounts).hasSize(1);
        var ps = projects.findByAccountIdOrderByIdAsc(clientAccounts.get(0).getId());
        assertThat(ps).extracting(Project::getAssetType).containsExactly(AssetType.WATER_SURVEY, AssetType.PIGGERY, AssetType.BOREHOLE);
        assertThat(ps).extracting(p -> p.getTotalDeposited().intValueExact()).containsExactly(20, 100, 700);
        assertThat(ps.get(2).getStatus()).isEqualTo(ProjectStatus.THRESHOLD_MET);
        Receipt deposit = receipts.findByBranchIdAndReceiptNoIgnoreCaseOrderByIdAsc(branch.getId(), "0004").get(0);
        long count = receipts.count();
        DepositAllocationRequest move = new DepositAllocationRequest();
        move.setProjectId(ps.get(1).getId()); move.setReason("Client chose piggery first");
        allocation.allocate(deposit.getId(), move, "test-clerk");
        var updated = projects.findByAccountIdOrderByIdAsc(clientAccounts.get(0).getId());
        assertThat(updated).extracting(p -> p.getTotalDeposited().intValueExact()).containsExactly(20, 800, 0);
        assertThat(updated.get(1).getStatus()).isEqualTo(ProjectStatus.THRESHOLD_MET);
        assertThat(updated.get(2).getStatus()).isEqualTo(ProjectStatus.SAVING);
        assertThat(receipts.count()).isEqualTo(count);
        assertThat(changes.findByReceiptIdOrderByIdDesc(deposit.getId())).hasSize(1);
        var repeated = importer.importReturn(new ByteArrayInputStream(filled), branch.getId());
        assertThat(repeated.getSkipped()).as(repeated.rows().toString()).isEqualTo(4);
        assertThat(projects.findById(ps.get(1).getId()).orElseThrow().getTotalDeposited()).isEqualByComparingTo("800");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/receipts/" + deposit.getId() + "/allocate"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/receipts/" + deposit.getId()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        move.setReason(" ");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> allocation.allocate(deposit.getId(), move, "test-clerk"))
                .hasMessageContaining("reason");

        byte[] unclear;
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(export.districtReturnTemplate(branch.getId())))) {
            row(wb.getSheet("Receipts"), 1, LocalDate.now().toString(), "0005", "ASSET_DEPOSIT", "MP", "Importtest",
                    null, null, null, null, null, null, null, null, null, null, null, null, 75);
            ByteArrayOutputStream out = new ByteArrayOutputStream(); wb.write(out); unclear = out.toByteArray();
        }
        var pending = importer.importReturn(new ByteArrayInputStream(unclear), branch.getId());
        assertThat(pending.getPosted()).as(pending.rows().toString()).isEqualTo(1);
        assertThat(pending.getPendingAllocations()).isEqualTo(1);
        Receipt unallocated = receipts.findByBranchIdAndReceiptNoIgnoreCaseOrderByIdAsc(branch.getId(), "0005").get(0);
        assertThat(unallocated.getProject()).isNull();
        DepositAllocationRequest create = new DepositAllocationRequest();
        create.setCreateProject(true); create.setAssetType(AssetType.FENCING); create.setReason("Client clarified fencing");
        Receipt assigned = allocation.allocate(unallocated.getId(), create, "test-clerk");
        assertThat(assigned.getProject().getAssetType()).isEqualTo(AssetType.FENCING);
        assertThat(projects.findById(assigned.getProject().getId()).orElseThrow().getTotalDeposited()).isEqualByComparingTo("75");
        assertThat(receipts.count()).isEqualTo(count + 1);
    }

    @Test
    void districtReturnRoundTripAndReimportIsSkipped() throws Exception {
        Branch mda = branches.findByCode("MDA").orElseThrow();
        byte[] template = export.districtReturnTemplate(mda.getId());

        LocalDate d = LocalDate.now().minusDays(1);
        String date = String.format("%02d/%02d/%d", d.getDayOfMonth(), d.getMonthValue(), d.getYear());
        byte[] filled;
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(template))) {
            Sheet s = wb.getSheet("Receipts");
            // Date, Receipt No, Type, First, Surname, ID, Phone, Gender, Village, Ward, District/Location, Category, Account No,
            // Asset Type, Asset Desc, Quotation, Target Date, Amount, Months, Method, Clerk, Notes
            // a war veteran joins (no national ID in the old registers)
            row(s, 1, date, "4817", "JOINING_FEE", "Cyrilo", "Chizengwe", null, "0772903006", "Male", "Loquate", "8", "Harare",
                    "WV", null, null, null, null, null, 10, null, "Cash", "Clerk MDA", null);
            // a non-member opens an account, paying the fee in two parts, then deposits for two projects
            row(s, 2, date, "4818", "ACCOUNT_OPENING", "Hebert", "Mutema", null, "0773103214", null, null, null, null,
                    null, "MDA2606ME", "BOREHOLE", "Borehole drilling", 1500, null, 20, null, "Cash", "Clerk MDA", null);
            row(s, 3, date, "4819", "ACCOUNT_OPENING", null, null, null, null, null, null, null, null,
                    null, "MDA2606ME", null, null, null, null, 30, null, "Cash", "Clerk MDA", null);
            row(s, 4, date, "4820", "ASSET_DEPOSIT", null, null, null, null, null, null, null, null,
                    null, "MDA2606ME", null, null, null, null, 800, null, "EcoCash", "Clerk MDA", null);
            row(s, 5, date, "4821", "ASSET_DEPOSIT", null, null, null, null, null, null, null, null,
                    null, "MDA2606ME", "PIGGERY", "Pig sty", 600, null, 100, null, "Cash", "Clerk MDA", null);
            // subscription by a non-member is refused
            row(s, 6, date, "4822", "SUBSCRIPTION", "Hebert", "Mutema", null, null, null, null, null, null,
                    null, null, null, null, null, null, 1, null, "Cash", "Clerk MDA", null);
            Sheet e = wb.getSheet("Expenditure");
            row(e, 1, date, "V1", "Airtime & travel", "Airtime", "Econet", 1, "Clerk MDA", null, "OPERATING", "USD");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            filled = out.toByteArray();
        }

        ExcelImportService.ImportResult first = importer.importReturn(new ByteArrayInputStream(filled), mda.getId());
        assertThat(first.getPosted()).as(first.rows().toString()).isEqualTo(6);
        assertThat(first.getErrors()).as(first.rows().toString()).isEqualTo(1);

        Client vet = clients.findByBranchAndFullName(mda.getId(), "Cyrilo Chizengwe").get(0);
        assertThat(vet.isSaccoMember()).isTrue();
        assertThat(vet.getCategory()).isEqualTo(MemberCategory.WAR_VETERAN);
        assertThat(vet.isJoiningFeePaid()).isTrue();
        assertThat(vet.getDistrict()).isEqualTo("Harare"); // assisted by Marondera, lives outside our branch areas
        assertThat(vet.getBranch().getCode()).isEqualTo("MDA");

        AssetAccount a = accounts.findByAccountNoIgnoreCase("MDA2606ME").orElseThrow();
        assertThat(a.getClient().isSaccoMember()).isFalse();
        assertThat(a.isActive()).isTrue();
        List<Project> ps = projects.findByAccountIdOrderByIdAsc(a.getId());
        assertThat(ps).extracting(Project::getAssetType).containsExactly(AssetType.BOREHOLE, AssetType.PIGGERY);
        assertThat(ps.get(0).getTotalDeposited()).isEqualByComparingTo("800");
        assertThat(ps.get(0).getStatus()).isEqualTo(ProjectStatus.THRESHOLD_MET);
        assertThat(ps.get(1).getTotalDeposited()).isEqualByComparingTo("100");

        ExcelImportService.ImportResult again = importer.importReturn(new ByteArrayInputStream(filled), mda.getId());
        assertThat(again.getPosted()).isZero();
        assertThat(again.getSkipped()).isEqualTo(6);

        assertThat(export.masterRegister(LocalDate.now())).isNotEmpty();

        // the same file uploaded under another branch is refused
        Branch wed = branches.findByCode("WED").orElseThrow();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> importer.importReturn(new ByteArrayInputStream(filled), wed.getId()))
                .hasMessageContaining("MDA's file");
    }

    @Test
    void summarySheetAddsUpTheClerksEntries() throws Exception {
        Branch mtk = branches.findByCode("MTK").orElseThrow();
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(export.districtReturnTemplate(mtk.getId())))) {
            Sheet s = wb.getSheet("Receipts");
            LocalDate d = LocalDate.of(2026, 10, 5);
            String[] types = {"JOINING_FEE", "ACCOUNT_OPENING", "ASSET_DEPOSIT", "ASSET_DEPOSIT"};
            double[] amounts = {10, 50, 300, 200};
            for (int i = 0; i < types.length; i++) {
                Row r = s.getRow(i + 1);
                r.getCell(0).setCellValue(d);
                r.createCell(2).setCellValue(types[i]);
                r.getCell(17).setCellValue(amounts[i]);
            }
            Row e = wb.getSheet("Expenditure").getRow(1);
            e.getCell(0).setCellValue(d);
            e.getCell(5).setCellValue(5);
            e.createCell(8).setCellValue("OPERATING");
            e.createCell(9).setCellValue("USD");
            Sheet sum = wb.getSheet("Summary");
            sum.getRow(2).getCell(1).removeFormula();
            sum.getRow(3).getCell(1).removeFormula();
            sum.getRow(2).getCell(1).setCellValue(d);
            sum.getRow(3).getCell(1).setCellValue(d);
            FormulaEvaluator ev = wb.getCreationHelper().createFormulaEvaluator();
            ev.evaluateAll();
            java.util.Map<String, Double> byLabel = new java.util.HashMap<>();
            for (Row r : sum) {
                if (r.getCell(0) == null || r.getCell(2) == null || r.getCell(2).getCellType() != CellType.FORMULA) continue;
                byLabel.put(r.getCell(0).getStringCellValue(), r.getCell(2).getNumericCellValue());
            }
            assertThat(byLabel.get("Asset finance deposit")).isEqualTo(500);
            assertThat(byLabel.get("TOTAL RECEIVED")).isEqualTo(560);
            assertThat(byLabel.get("Total spent")).isEqualTo(5);
            assertThat(byLabel.get("Collections less recorded operating costs")).isEqualTo(555);
        }
    }

    private static void row(Sheet s, int idx, Object... values) {
        Row r = s.createRow(idx);
        for (int i = 0; i < values.length; i++) {
            Object v = values[i];
            if (v == null) continue;
            if (v instanceof Number n) r.createCell(i).setCellValue(n.doubleValue());
            else r.createCell(i).setCellValue(v.toString());
        }
    }
    @Test
    void checksPreserveExtendedColumnsAndBlankTemplateImportsNothing() throws Exception {
        Branch gmz = branches.findByCode("GMZ").orElseThrow();
        byte[] template = export.districtReturnTemplate(gmz.getId());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> importer.importReturn(new ByteArrayInputStream(template), gmz.getId()))
                .isInstanceOf(zw.co.zimfete.afs.service.BusinessException.class).hasMessageContaining("No transaction rows were found");
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(template))) {
            Sheet s = wb.getSheet("Receipts");
            assertThat(s.getRow(0).getCell(22).getStringCellValue()).isEqualTo("Opening Allocation");
            assertThat(s.getRow(0).getCell(23).getStringCellValue()).isEqualTo("Deposit Allocation");
            assertThat(s.getRow(0).getCell(24).getStringCellValue()).isEqualTo("Project ID");
            assertThat(s.getRow(0).getCell(25).getStringCellValue()).isEqualTo("Check");
            assertThat(wb.getSheet("Expenditure").getRow(0).getCell(7).getStringCellValue()).isEqualTo("Report Date");
            assertThat(wb.getSheet("Expenditure").getRow(0).getCell(11).getStringCellValue()).isEqualTo("Check");
            assertThat(wb.getSheet("Daily return").getRow(1).getCell(0).getCellStyle().getLocked()).isFalse();
            Row row = s.getRow(1);
            row.getCell(0).setCellValue(LocalDate.of(2026,10,5)); row.getCell(1).setCellValue("SPLIT-CHECK");
            row.getCell(2).setCellValue("ACCOUNT_OPENING"); row.getCell(12).setCellValue("GMZ2601ME");
            row.getCell(17).setCellValue(105); row.getCell(22).setCellValue(5); row.getCell(23).setCellValue(100); row.getCell(24).setCellValue(1);
            assertThat(wb.getCreationHelper().createFormulaEvaluator().evaluate(row.getCell(25)).getStringValue()).isEqualTo("OK");
        }
    }

    @Test
    void checkColumnExplainsWhatIsWrong() throws Exception {
        Branch gmz = branches.findByCode("GMZ").orElseThrow();
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(export.districtReturnTemplate(gmz.getId())))) {
            Sheet s = wb.getSheet("Receipts");
            LocalDate d = LocalDate.of(2026, 10, 5);
            Object[][] rows = {
                    // type, account, name, category, amount → expected check
                    {"ASSET_DEPOSIT", null, "Rudo", null, 100.0, "Account No needed"},
                    {"JOINING_FEE", null, "Tendai", null, 10.0, "Category needed (members only)"},
                    {"JOINING_FEE", null, "Tendai", "WAR_VETERAN", 20.0, "Joining fee is $10"},
                    {"ACCOUNT_OPENING", "GMZ2601ME", "Rudo", null, 60.0, "Opening fee is at most $50"},
                    {"ACCOUNT_OPENING", "GMZ2601ME", "Rudo", null, 50.0, "OK"},
                    {"ASSET_DEPOSIT", "GMZ2601ME", null, null, 300.0, "OK"},
                    {"LOAN_REPAYMENT", "GMZ2699ME", null, null, 40.0, "Account No not on the Accounts list: check it"},
            };
            for (int i = 0; i < rows.length; i++) {
                Row r = s.getRow(i + 1);
                r.getCell(0).setCellValue(d);
                r.getCell(1).setCellValue("R" + i);
                r.getCell(2).setCellValue((String) rows[i][0]);
                if (rows[i][1] != null) r.getCell(12).setCellValue((String) rows[i][1]);
                if (rows[i][2] != null) r.getCell(3).setCellValue((String) rows[i][2]);
                if (rows[i][3] != null) r.getCell(11).setCellValue((String) rows[i][3]);
                r.getCell(17).setCellValue((Double) rows[i][4]);
            }
            Row missingDate = s.getRow(rows.length + 1);
            missingDate.getCell(1).setCellValue("R99");
            FormulaEvaluator ev = wb.getCreationHelper().createFormulaEvaluator();
            ev.evaluateAll();
            for (int i = 0; i < rows.length; i++) {
                assertThat(s.getRow(i + 1).getCell(ExcelExportService.RETURN_RECEIPT_COLUMNS.length).getStringCellValue()).as("row " + (i + 2)).isEqualTo(rows[i][5]);
            }
            assertThat(s.getRow(rows.length + 1).getCell(ExcelExportService.RETURN_RECEIPT_COLUMNS.length).getStringCellValue()).isEqualTo("Date missing");
            assertThat(s.getRow(rows.length + 2).getCell(ExcelExportService.RETURN_RECEIPT_COLUMNS.length).getStringCellValue()).isEmpty(); // untouched rows stay blank
            assertThat(s.getDataValidations()).hasSizeGreaterThanOrEqualTo(10);
        }
    }


}
