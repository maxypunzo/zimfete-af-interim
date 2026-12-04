package zw.co.zimfete.afs.web;

import java.io.IOException;
import java.time.YearMonth;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import zw.co.zimfete.afs.service.ActivityReportService;
import zw.co.zimfete.afs.service.ActivityReportService.Activity;

@Controller
@RequestMapping("/reports/activity")
public class ActivityReportController {
    private final ActivityReportService reports;
    public ActivityReportController(ActivityReportService reports) { this.reports = reports; }
    @GetMapping
    public String page(@RequestParam(defaultValue = "LOAN_REPAYMENT") Activity activity,
                       @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
                       @RequestParam(required = false) Long branchId, Model model) {
        YearMonth m = month == null ? YearMonth.now() : month;
        model.addAttribute("r", report(activity, m, branchId));
        model.addAttribute("activities", Activity.values());
        model.addAttribute("activity", activity); model.addAttribute("month", m); model.addAttribute("branchId", branchId);
        return "reports/activity";
    }
    @GetMapping("/download.xlsx")
    public ResponseEntity<byte[]> download(@RequestParam(defaultValue = "LOAN_REPAYMENT") Activity activity,
                       @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
                       @RequestParam(required = false) Long branchId) throws IOException {
        YearMonth m = month == null ? YearMonth.now() : month;
        return ReportController.file(reports.excel(report(activity, m, branchId)), "ZimFete-" + activity + "-" + m + ".xlsx");
    }
    private ActivityReportService.Report report(Activity activity, YearMonth month, Long branchId) {
        try { return reports.report(activity, month.atDay(1), month.atEndOfMonth(), branchId); }
        catch (IllegalArgumentException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage()); }
    }
}
