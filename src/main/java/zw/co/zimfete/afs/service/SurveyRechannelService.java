package zw.co.zimfete.afs.service;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import zw.co.zimfete.afs.domain.*;
import zw.co.zimfete.afs.repo.*;
@Service
public class SurveyRechannelService {
    private final ReceiptRepository receipts;
    private final ProjectRepository projects;
    private final AssetAccountRepository accounts;
    private final BranchRepository branches;
    private final SurveyRechannelRepository history;
    private final StatusService status;
    private final EntityManager em;
    public SurveyRechannelService(ReceiptRepository receipts,ProjectRepository projects,AssetAccountRepository accounts,
            BranchRepository branches,SurveyRechannelRepository history,StatusService status,EntityManager em) {
        this.receipts=receipts; this.projects=projects; this.accounts=accounts; this.branches=branches;
        this.history=history; this.status=status; this.em=em;
    }
    @Transactional
    public void move(Long receiptId,Long projectId,boolean notDone,String reason,String actor) {
        Receipt r=receipts.findById(receiptId).orElseThrow(() -> new BusinessException("Receipt not found."));
        Project p=projects.findById(projectId).orElseThrow(() -> new BusinessException("Project not found."));
        accounts.findForPayment(p.getAccount().getId()).orElseThrow();
        branches.lockForReturn(r.getBranch().getId()).orElseThrow();
        receipts.flush(); ReceiptLocks.lock(r,em); em.refresh(p);
        if (!notDone) throw new BusinessException("Confirm that this payment was for a water survey that has not been carried out.");
        if (reason==null || reason.isBlank() || reason.length()>1000) throw new BusinessException("Record the client's instruction (up to 1000 characters).");
        if (r.isReversed() || !r.isCash() || Receipt.SOURCE_OLD_CASHBOOK.equals(r.getSource())
                || r.isTransferredToSavings() || r.getType()!=ReceiptType.OTHER_INCOME || r.getProject()!=null
                || r.getClient()==null || r.getPaymentTotal().compareTo(r.getAmount())!=0)
            throw new BusinessException("Choose a full, verified water survey receipt recorded as Other income. Split receipts and other fee types cannot be converted.");
        if (!r.getClient().getId().equals(p.getClient().getId()) || p.getAccount().isClosed())
            throw new BusinessException("Choose an open asset finance account belonging to this client.");
        if (p.isLoanStarted() || p.getProjectStartDate()!=null ||
                !(p.getStatus()==ProjectStatus.SAVING || p.getStatus()==ProjectStatus.THRESHOLD_MET))
            throw new BusinessException("Choose an unapproved project still accepting deposits.");
        history.save(new SurveyRechannel(r,p,reason.trim(),actor));
        r.setType(ReceiptType.ASSET_DEPOSIT); r.setAccount(p.getAccount()); r.setProject(p);
        r.setDescription((r.getDescription()==null ? "" : r.getDescription()+" | ")
                + "Unused water survey rechannelled from OTHER_INCOME to asset deposit by "+actor+" on "+java.time.LocalDate.now()+": "+reason.trim());
        receipts.saveAndFlush(r); status.recalcProject(p);
    }
}
