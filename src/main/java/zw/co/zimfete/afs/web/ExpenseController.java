package zw.co.zimfete.afs.web;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import zw.co.zimfete.afs.config.AfsProperties;
import zw.co.zimfete.afs.domain.Expense;
import zw.co.zimfete.afs.repo.BranchRepository;
import zw.co.zimfete.afs.repo.ExpenseRepository;
import zw.co.zimfete.afs.service.ReportService;
import zw.co.zimfete.afs.service.ExpenseReviewService;
import zw.co.zimfete.afs.service.BusinessException;

@Controller
@RequestMapping("/expenses")
public class ExpenseController {
    private final ExpenseRepository expenses;
    private final BranchRepository branches;
    private final AfsProperties props;
    private final ExpenseReviewService review;

    public ExpenseController(ExpenseRepository expenses, BranchRepository branches, AfsProperties props, ExpenseReviewService review) {
        this.expenses = expenses;
        this.branches = branches;
        this.props = props;
        this.review = review;
    }

    @GetMapping
    public String list(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                       @RequestParam(required = false) Long branchId, Model model) {
        LocalDate t = to != null ? to : LocalDate.now();
        LocalDate f = from != null ? from : t.withDayOfMonth(1);
        List<Expense> list = expenses.find(f, t, branchId);
        model.addAttribute("expenses", list);
        model.addAttribute("total", ReportService.sum(list.stream().filter(e -> !e.isReviewRequired() && !e.isProjectDisbursement()).map(Expense::getAmount)));
        model.addAttribute("reviewTotal", ReportService.sum(list.stream().filter(Expense::isReviewRequired).map(Expense::getAmount)));
        model.addAttribute("from", f);
        model.addAttribute("to", t);
        model.addAttribute("branchId", branchId);
        return "expenses/list";
    }

    @PostMapping
    @org.springframework.transaction.annotation.Transactional
    public String add(@RequestParam Long branchId, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate expenseDate,
                      @RequestParam String category, @RequestParam(required = false) String description,
                      @RequestParam(required = false) String payee, @RequestParam(required = false) String voucherNo,
                      @RequestParam BigDecimal amount, @RequestParam(defaultValue = "OPERATING") String paymentKind,
                      @RequestParam(defaultValue = "USD") String currency,
                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate reportDate,
                      @RequestParam(required = false) String notes, RedirectAttributes ra) {
        if (amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 2 || amount.precision() - amount.scale() > 12
                || !currency.equalsIgnoreCase("USD") || !(paymentKind.equals("OPERATING") || paymentKind.equals("REVIEW"))
                || voucherNo == null || voucherNo.isBlank() || description == null || description.isBlank() || payee == null || payee.isBlank()
                || voucherNo.length() > 255 || description.length() > 255 || payee.length() > 255 || notes != null && notes.length() > 1000) {
            ra.addFlashAttribute("error", "Enter a positive USD amount with at most two decimals, a stable reference, recipient, purpose and valid payment kind. Use REVIEW for unclear classification. Keep notes within 1000 characters.");
            return "redirect:/expenses";
        }
        var branch = branches.lockForReturn(branchId).orElseThrow();
        if (!expenses.findByBranchIdAndVoucherNoIgnoreCase(branchId, voucherNo.trim()).isEmpty()) {
            ra.addFlashAttribute("error", "That payment reference already exists at this branch. Review it instead of posting it twice.");
            return "redirect:/expenses";
        }
        Expense e = new Expense();
        e.setBranch(branch);
        e.setExpenseDate(expenseDate);
        e.setCategory(category);
        e.setDescription(description);
        e.setPayee(payee);
        e.setVoucherNo(voucherNo.trim());
        e.setAmount(amount);
        e.setCapturedBy(props.officerName());
        e.setReviewRequired(paymentKind.equals("REVIEW")); e.setReportDate(reportDate == null ? expenseDate : reportDate); e.setReviewNotes(notes);
        expenses.save(e);
        ra.addFlashAttribute("message", paymentKind.equals("REVIEW") ? "Payment saved for review; excluded from confirmed operating expenditure." : "Expenditure of $" + amount + " recorded.");
        return "redirect:/expenses";
    }

    @PostMapping("/{id}/classify")
    public String classify(@PathVariable Long id, @RequestParam String category, @RequestParam String reason,
                           java.security.Principal principal, RedirectAttributes flash) {
        try { review.classifyAsOperating(id, category, reason, principal.getName()); flash.addFlashAttribute("message", "Payment classified as operating expenditure. The original payment date, amount and reference are unchanged."); }
        catch (BusinessException e) { flash.addFlashAttribute("error", e.getMessage()); }
        return "redirect:/expenses";
    }

    @PostMapping("/{id}/delete")
    public String delete(@PathVariable Long id, RedirectAttributes ra) {
        expenses.deleteById(id);
        ra.addFlashAttribute("message", "Expenditure line deleted.");
        return "redirect:/expenses";
    }
}
