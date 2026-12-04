package zw.co.zimfete.afs.service;

import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import java.util.Arrays;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import zw.co.zimfete.afs.domain.Expense;
import zw.co.zimfete.afs.repo.*;

@Service
public class ExpenseReviewService {
    private final ExpenseRepository expenses;
    private final BranchRepository branches;
    private final EntityManager em;
    public ExpenseReviewService(ExpenseRepository expenses, BranchRepository branches, EntityManager em) {
        this.expenses = expenses; this.branches = branches; this.em = em;
    }
    @Transactional
    public void classifyAsOperating(Long id, String category, String reason, String actor) {
        var expense = expenses.findById(id).orElseThrow(() -> new BusinessException("Payment not found."));
        branches.lockForReturn(expense.getBranch().getId()).orElseThrow(); em.refresh(expense);
        if (!expense.isReviewRequired() || expense.isProjectDisbursement()) throw new BusinessException("Only an unclassified payment can be confirmed here.");
        if (!Arrays.asList(Expense.CATEGORIES).contains(category)) throw new BusinessException("Choose an operating expense category.");
        if (reason == null || reason.isBlank()) throw new BusinessException("Record the evidence confirming this is operating expenditure. Transfers, banking and loan disbursements are not operating expenses.");
        String notes = (expense.getReviewNotes() == null ? "" : expense.getReviewNotes() + "\n") + LocalDate.now() + " by " + actor
                + ": confirmed operating expenditure, " + category + ". " + reason.trim();
        if (notes.length() > 1000) throw new BusinessException("Keep combined payment review notes within 1000 characters.");
        expense.setCategory(category); expense.setReviewRequired(false); expense.setReviewNotes(notes); expenses.save(expense);
    }
}
