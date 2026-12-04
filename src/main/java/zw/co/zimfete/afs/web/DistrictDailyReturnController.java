package zw.co.zimfete.afs.web;

import java.time.LocalDate;
import java.security.Principal;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import zw.co.zimfete.afs.domain.DistrictDailyReturn;
import zw.co.zimfete.afs.repo.DistrictDailyReturnRepository;
import zw.co.zimfete.afs.service.*;

@Controller
@RequestMapping("/district-daily")
public class DistrictDailyReturnController {
    private final DistrictDailyReturnRepository returns;
    private final DistrictDailyReturnService service;
    public DistrictDailyReturnController(DistrictDailyReturnRepository returns, DistrictDailyReturnService service) {
        this.returns = returns; this.service = service;
    }
    @GetMapping
    public String form(@RequestParam(required = false) Long branchId,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date, Model model) {
        Long branch = branchId == null ? (Long) model.getAttribute("hqBranchId") : branchId;
        LocalDate day = date == null ? LocalDate.now() : date;
        var saved = branch == null ? null : returns.findByBranchIdAndReportDate(branch, day).orElse(null);
        DistrictDailyReturn form = saved == null ? new DistrictDailyReturn() : saved;
        if (saved == null) form.setReportDate(day);
        model.addAttribute("form", form); model.addAttribute("existing", saved);
        model.addAttribute("branchId", branch);
        return "district-daily";
    }
    @PostMapping
    public String save(@ModelAttribute("form") DistrictDailyReturn form, BindingResult binding,
                       @RequestParam Long branchId, @RequestParam(defaultValue = "false") boolean correction,
                       @RequestParam(required = false) String reason, Principal principal, Model model, RedirectAttributes flash) {
        try {
            if (binding.hasErrors()) throw new BusinessException("Check dates, inquiry counts and reported amounts.");
            String actor = principal.getName();
            if (correction) service.correct(branchId, form.getReportDate(), form.getSourceDate(), form.getPhysicalInquiries(), form.getPhoneInquiries(),
                    form.getReportedCollections(), form.getReportedExpenditure(), form.getCapturedBy(), form.getNotes(), reason, actor);
            else service.record(branchId, form.getReportDate(), form.getSourceDate(), form.getPhysicalInquiries(), form.getPhoneInquiries(),
                    form.getReportedCollections(), form.getReportedExpenditure(), form.getCapturedBy(), form.getNotes());
            flash.addFlashAttribute("message", "Daily declaration saved. It does not create or duplicate receipts or payments.");
            return "redirect:/reports/daily?from=" + form.getReportDate() + "&branchId=" + branchId;
        } catch (BusinessException e) {
            model.addAttribute("error", e.getMessage()); model.addAttribute("branchId", branchId);
            model.addAttribute("existing", form.getReportDate() == null ? null : returns.findByBranchIdAndReportDate(branchId, form.getReportDate()).orElse(null));
            return "district-daily";
        }
    }
}
