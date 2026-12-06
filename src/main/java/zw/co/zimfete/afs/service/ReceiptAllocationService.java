package zw.co.zimfete.afs.service;

import jakarta.persistence.EntityManager;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import zw.co.zimfete.afs.domain.*;
import zw.co.zimfete.afs.repo.*;

@Service
public class ReceiptAllocationService {
    private final ReceiptRepository receipts;
    private final AssetAccountRepository accounts;
    private final ProjectRepository projects;
    private final ReceiptAllocationChangeRepository changes;
    private final ProjectService projectService;
    private final StatusService status;
    private final EntityManager entityManager;
    public ReceiptAllocationService(ReceiptRepository receipts, AssetAccountRepository accounts, ProjectRepository projects,
            ReceiptAllocationChangeRepository changes, ProjectService projectService, StatusService status, EntityManager entityManager) {
        this.receipts = receipts; this.accounts = accounts; this.projects = projects; this.changes = changes;
        this.projectService = projectService; this.status = status; this.entityManager = entityManager;
    }

    public List<Project> targets(Receipt receipt) {
        if (receipt.getAccount() == null || receipt.getAccount().isClosed()) return List.of();
        return projects.findByAccountIdOrderByIdAsc(receipt.getAccount().getId()).stream()
                .filter(ReceiptAllocationService::saving)
                .filter(p -> receipt.getProject() == null || !p.getId().equals(receipt.getProject().getId())).toList();
    }

    public List<ReceiptAllocationChange> history(Receipt receipt) {
        return receipt.getAllocations().stream().flatMap(r -> changes.findByReceiptIdOrderByIdDesc(r.getId()).stream())
                .sorted(Comparator.comparing(ReceiptAllocationChange::getId).reversed()).toList();
    }

    @Transactional
    public Receipt allocate(Long receiptId, DepositAllocationRequest request, String actor) {
        Receipt receipt = receipts.findById(receiptId).orElseThrow(() -> new BusinessException("Receipt not found."));
        if (!receipt.isAllocatableDeposit()) throw new BusinessException("Only a non-reversed deposit with a verified, open account can be allocated. Opening fees and repayments cannot be moved this way.");
        var account = accounts.findForPayment(receipt.getAccount().getId()).orElseThrow();
        receipts.flush();
        ReceiptLocks.lock(receipt,entityManager);
        entityManager.refresh(account);
        if (!receipt.isAllocatableDeposit() || account.isClosed()) throw new BusinessException("This deposit is no longer available for allocation.");
        String reason = request.getReason() == null ? "" : request.getReason().trim();
        if (reason.isEmpty() || reason.length() > 1000) throw new BusinessException("Record a reason between 1 and 1000 characters.");
        Project from = receipt.getProject();
        if (from != null) {
            entityManager.refresh(from);
            if (from.getAssetType()==AssetType.WATER_SURVEY && (!request.isSurveyNotDone() || receipt.getPaymentTotal().compareTo(receipt.getAmount())!=0))
                throw new BusinessException("Only the full water survey receipt can be moved, and you must confirm the survey has not been carried out.");
            if (!(saving(from) || from.getStatus() == ProjectStatus.CANCELLED && !from.isLoanStarted() && from.getProjectStartDate() == null))
                throw new BusinessException("Review the source project's history or approval first. Deposits already used for an approved or disbursed loan cannot be moved here.");
        }
        Project to;
        if (request.isCreateProject()) {
            if (request.getProjectId() != null) throw new BusinessException("Choose an existing project or create a new one, not both.");
            ProjectRequest newProject = new ProjectRequest();
            newProject.setAssetType(request.getAssetType()); newProject.setAssetDescription(request.getAssetDescription());
            to = projectService.create(account.getId(), newProject, Receipt.SOURCE_MANUAL);
        } else {
            if (request.getProjectId() == null) throw new BusinessException("Choose the destination project, or select Create a new project.");
            to = projects.findById(request.getProjectId()).orElseThrow(() -> new BusinessException("Destination project not found."));
            if (!to.getAccount().getId().equals(account.getId())) throw new BusinessException("The destination must belong to the same account and client.");
            entityManager.refresh(to);
            if (!saving(to)) throw new BusinessException("Choose a savings-stage destination project. Approved, historical, cancelled or running-loan projects need review first.");
        }
        if (from != null && from.getId().equals(to.getId())) throw new BusinessException("This deposit is already allocated to that project.");
        changes.save(new ReceiptAllocationChange(receipt, from, to, reason, actor));
        receipt.setProject(to);
        receipts.saveAndFlush(receipt);
        if (from != null) status.recalcProject(from);
        status.recalcProject(to);
        return receipt;
    }

    private static boolean saving(Project project) {
        return !project.isLoanStarted() && project.getProjectStartDate() == null
                && (project.getStatus() == ProjectStatus.SAVING || project.getStatus() == ProjectStatus.THRESHOLD_MET);
    }
}
