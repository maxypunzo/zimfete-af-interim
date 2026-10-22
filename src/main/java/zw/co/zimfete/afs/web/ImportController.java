package zw.co.zimfete.afs.web;

import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import zw.co.zimfete.afs.repo.BranchRepository;
import zw.co.zimfete.afs.service.BusinessException;
import zw.co.zimfete.afs.service.ExcelExportService;
import zw.co.zimfete.afs.service.ExcelImportService;
import zw.co.zimfete.afs.service.OldRegisterMigrationService;

/** District returns: download the blank template for a clerk, upload what they send back on WhatsApp. */
@Controller
@RequestMapping("/import")
public class ImportController {
    private static final String REPORT = "oldRegisterReport";
    private static final String UPLOAD_REVIEWS = "districtUploadReviews";
    public record UploadReview(String id, String fileName, String branchName, Long branchId,
                               LocalDateTime uploadedAt, ExcelImportService.ImportResult result) { }

    private final ExcelImportService importer;
    private final ExcelExportService excel;
    private final BranchRepository branches;
    private final OldRegisterMigrationService migration;

    public ImportController(ExcelImportService importer, ExcelExportService excel, BranchRepository branches,
                            OldRegisterMigrationService migration) {
        this.importer = importer;
        this.excel = excel;
        this.branches = branches;
        this.migration = migration;
    }

    @GetMapping
    public String page(@RequestParam(required = false) String review, Model model, HttpSession session) {
        model.addAttribute("oldImported", migration.alreadyImported());
        List<UploadReview> reviews = reviews(session);
        model.addAttribute("uploadReviews", reviews);
        UploadReview selected = review == null ? (reviews.isEmpty() ? null : reviews.get(0))
                : reviews.stream().filter(r -> r.id().equals(review)).findFirst().orElse(null);
        if (selected != null) {
            model.addAttribute("uploadReview", selected);
            model.addAttribute("result", selected.result());
            model.addAttribute("fileName", selected.fileName());
            if (!model.containsAttribute("branchId")) model.addAttribute("branchId", selected.branchId());
        }
        Object uploadError = session.getAttribute("districtUploadError");
        if (uploadError != null) {
            model.addAttribute("error", uploadError);
            session.removeAttribute("districtUploadError");
        }
        return "import";
    }

    /** One-off: the previous AFM's workbook. */
    @PostMapping("/old-register")
    public String oldRegister(@RequestParam("file") MultipartFile file,
                              @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asAt,
                              Model model, HttpSession session) {
        try {
            OldRegisterMigrationService.Result r = migration.migrate(file.getInputStream(), asAt);
            session.setAttribute(REPORT, migration.reportWorkbook(r));
            model.addAttribute("r", r);
            return "import-old-result";
        } catch (BusinessException e) {
            model.addAttribute("error", e.getMessage());
        } catch (Exception e) {
            model.addAttribute("error", "Could not import " + file.getOriginalFilename() + ": " + e.getMessage());
        }
        model.addAttribute("oldImported", migration.alreadyImported());
        return "import";
    }

    @GetMapping("/old-register/report.xlsx")
    public ResponseEntity<byte[]> oldRegisterReport(HttpSession session) {
        byte[] data = (byte[]) session.getAttribute(REPORT);
        if (data == null) return ResponseEntity.notFound().build();
        return ReportController.file(data, "Old-register-import-to-confirm.xlsx");
    }

    @PostMapping
    public String upload(@RequestParam(required = false) Long branchId,
                         @RequestParam(value = "file", required = false) MultipartFile file, RedirectAttributes flash, HttpSession session) {
        flash.addFlashAttribute("branchId", branchId);
        if (branchId == null || file == null || file.isEmpty()) {
            flash.addFlashAttribute("error", branchId == null ? "Choose the branch that sent the return." : "Choose the Excel file the clerk sent.");
            return "redirect:/import";
        }
        try {
            var result = importer.importReturn(file.getInputStream(), branchId);
            var review = new UploadReview(UUID.randomUUID().toString(), file.getOriginalFilename(),
                    branches.findById(branchId).orElseThrow().getName(), branchId, LocalDateTime.now(), result);
            var reviews = new ArrayList<>(reviews(session));
            reviews.add(0, review);
            session.setAttribute(UPLOAD_REVIEWS, List.copyOf(reviews.subList(0, Math.min(10, reviews.size()))));
            flash.addFlashAttribute("message", "Import finished: " + result.getPosted() + " posted, "
                    + result.getSkipped() + " already captured, " + result.getErrors() + " need attention. See the row report below.");
        } catch (BusinessException e) {
            flash.addFlashAttribute("error", e.getMessage());
        } catch (Exception e) {
            flash.addFlashAttribute("error", "Could not read " + file.getOriginalFilename() + " as an Excel file: " + e.getMessage());
        }
        return "redirect:/import";
    }

    @SuppressWarnings("unchecked")
    private List<UploadReview> reviews(HttpSession session) {
        Object saved = session.getAttribute(UPLOAD_REVIEWS);
        return saved == null ? List.of() : (List<UploadReview>) saved;
    }

    @GetMapping("/attention.csv")
    public ResponseEntity<byte[]> attention(@RequestParam String review, HttpSession session) {
        UploadReview selected = reviews(session).stream().filter(r -> r.id().equals(review)).findFirst().orElse(null);
        if (selected == null) return ResponseEntity.notFound().build();
        StringBuilder csv = new StringBuilder("\uFEFFBranch,File,Sheet,Excel row,Client or account,Receipt or voucher,Reason\r\n");
        for (var row : selected.result().getAttentionRows()) {
            String[] fields = {selected.branchName(), selected.fileName(), row.sheet(), Integer.toString(row.row()), row.client(), row.reference(), row.message()};
            csv.append(java.util.Arrays.stream(fields).map(ImportController::csvCell).collect(java.util.stream.Collectors.joining(","))).append("\r\n");
        }
        return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=Import-needs-attention.csv")
                .header("Cache-Control", "no-store")
                .contentType(org.springframework.http.MediaType.parseMediaType("text/csv;charset=UTF-8"))
                .body(csv.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static String csvCell(String value) {
        String text = value == null ? "" : value;
        if (text.stripLeading().matches("(?s)^[=+@-].*")) text = "'" + text;
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }

    @GetMapping("/template")
    public ResponseEntity<byte[]> template(@RequestParam Long branchId) throws IOException {
        String code = branches.findById(branchId).orElseThrow().getCode();
        return ReportController.file(excel.districtReturnTemplate(branchId), "ZimFete-AF-Return-" + code + ".xlsx");
    }
}
