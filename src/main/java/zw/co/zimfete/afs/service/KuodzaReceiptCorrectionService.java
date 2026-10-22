package zw.co.zimfete.afs.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import zw.co.zimfete.afs.domain.*;
import zw.co.zimfete.afs.repo.*;

/** Guarded correction of the specific records confirmed by the user, never a general merge heuristic. */
@Service
public class KuodzaReceiptCorrectionService {
    private final AssetAccountRepository accounts;
    private final ProjectRepository projects;
    private final ReceiptRepository receipts;
    private final StatusService status;
    public KuodzaReceiptCorrectionService(AssetAccountRepository accounts, ProjectRepository projects,
                                         ReceiptRepository receipts, StatusService status) {
        this.accounts = accounts;
        this.projects = projects;
        this.receipts = receipts;
        this.status = status;
    }

    @Transactional
    public void apply() {
        AssetAccount original = account("MRW2601ME");
        AssetAccount accidental = account("MRW2602ME");
        require(original.getClient().getId().equals(accidental.getClient().getId())
                && "Nicholas Kuodza".equalsIgnoreCase(original.getClient().getFullName()), "Unexpected client identity.");
        List<Receipt> originalRows = receipts.findByAccountIdOrderByReceiptDateAscIdAsc(original.getId());
        // Already applied: do not alter any subsequent genuine payments.
        if (originalRows.stream().anyMatch(r -> "4802".equals(r.getReceiptNo()) && r.getPayment() != null
                && r.getPayment().getAllocations().size() == 2 && r.getPaymentTotal().compareTo(new BigDecimal("35")) == 0)
                && accidental.isClosed()) return;
        require(!original.isClosed() && !accidental.isClosed(), "An account has already been closed.");
        List<Receipt> accidentalRows = receipts.findByAccountIdOrderByReceiptDateAscIdAsc(accidental.getId());
        require(originalRows.size() == 2 && accidentalRows.size() == 2, "Unexpected additional account payments.");
        Receipt first = line(originalRows, "4801", ReceiptType.ACCOUNT_OPENING, "45");
        Receipt retry = line(originalRows, "MRW-R000002", ReceiptType.ACCOUNT_OPENING, "5");
        Receipt duplicate = line(accidentalRows, "4208", ReceiptType.ACCOUNT_OPENING, "5");
        Receipt deposit = line(accidentalRows, "4802", ReceiptType.ASSET_DEPOSIT, "30");
        require(first.getReceiptDate().equals(java.time.LocalDate.of(2026, 8, 1))
                && retry.getReceiptDate().equals(first.getReceiptDate())
                && deposit.getReceiptDate().equals(java.time.LocalDate.of(2026, 10, 8))
                && duplicate.getReceiptDate().equals(deposit.getReceiptDate()), "Unexpected receipt dates.");
        require(first.getBranch().getId().equals(deposit.getBranch().getId())
                && retry.getBranch().getId().equals(deposit.getBranch().getId())
                && duplicate.getBranch().getId().equals(deposit.getBranch().getId()), "Unexpected receipt branches.");
        require(originalRows.stream().allMatch(r -> r.getClient().getId().equals(original.getClient().getId()))
                && accidentalRows.stream().allMatch(r -> r.getClient().getId().equals(original.getClient().getId())), "Unexpected receipt payer.");
        Project target = soleSavingProject(original);
        Project mistaken = soleSavingProject(accidental);
        require(deposit.getProject() != null && deposit.getProject().getId().equals(mistaken.getId())
                && target.getTotalDeposited().signum() == 0 && mistaken.getTotalDeposited().compareTo(new BigDecimal("30")) == 0
                && target.getTotalRepaid().signum() == 0 && mistaken.getTotalRepaid().signum() == 0, "Unexpected project balances or dependencies.");
        require(deposit.getPayment() != null && retry.getPayment() != null && duplicate.getPayment() != null
                && deposit.getAllocations().size() == 1 && retry.getAllocations().size() == 1
                && duplicate.getAllocations().size() == 1, "Run the physical receipt upgrade first; allocations must be unchanged.");
        require(java.util.Objects.equals(retry.getPaymentMethod(), deposit.getPaymentMethod())
                && java.util.Objects.equals(retry.getReference(), deposit.getReference()), "Payment methods or references differ; confirm before combining.");
        String audit = "CORRECTED " + LocalDateTime.now() + ": user confirmed receipt 4802 is one $35 payment ($5 opening fee + $30 deposit) on MRW2601ME.";
        ReceiptPayment oldHeader = retry.getPayment();
        oldHeader.getAllocations().remove(retry);
        oldHeader.supersedeWith(deposit.getPayment(), audit + " Original generated number MRW-R000002 retained here for audit.");
        retry.setPayment(deposit.getPayment());
        deposit.getPayment().getAllocations().add(retry);
        deposit.getPayment().setTotal(new BigDecimal("35.00"));
        retry.setReceiptNo("4802");
        // The retry was backdated to the first payment; the actual second payment date belongs on both allocations.
        retry.setReceiptDate(deposit.getReceiptDate());
        note(retry, audit + " Previously MRW-R000002 dated " + first.getReceiptDate() + ".");
        deposit.setAccount(original);
        deposit.setProject(target);
        note(deposit, audit + " Previously allocated to MRW2602ME, project " + mistaken.getId() + ".");
        duplicate.setReversed(true);
        note(duplicate, audit + " Duplicate $5 entry captured as 4208 reversed; no additional cash was received.");
        receipts.flush();
        status.recalcAccount(original);
        status.recalcAccount(accidental);
        status.recalcProject(target);
        status.recalcProject(mistaken);
        status.recalcClient(original.getClient());
        mistaken.setStatus(ProjectStatus.CANCELLED);
        mistaken.setNotes((mistaken.getNotes() == null ? "" : mistaken.getNotes() + "\n") + audit + " Accidental project cancelled after moving its only deposit.");
        accidental.setClosed(true);
        accidental.setNotes((accidental.getNotes() == null ? "" : accidental.getNotes() + "\n") + audit + " Accidental account closed after dependency checks.");
        projects.save(mistaken);
        accounts.save(accidental);
    }
    private AssetAccount account(String number) {
        var account = accounts.findByAccountNoIgnoreCase(number).orElseThrow(() -> new BusinessException("Correction refused: missing account " + number));
        return accounts.findForPayment(account.getId()).orElseThrow();
    }
    private Project soleSavingProject(AssetAccount account) {
        var list = projects.findByAccountIdOrderByIdAsc(account.getId());
        require(list.size() == 1 && list.get(0).getStatus() == ProjectStatus.SAVING
                && list.get(0).getAssetType() == AssetType.IRRIGATION, "Unexpected projects on " + account.getAccountNo());
        return list.get(0);
    }
    private Receipt line(List<Receipt> rows, String number, ReceiptType type, String amount) {
        return rows.stream().filter(r -> number.equals(r.getReceiptNo()) && r.getType() == type && !r.isReversed()
                && r.getAmount().compareTo(new BigDecimal(amount)) == 0).findFirst()
                .orElseThrow(() -> new BusinessException("Correction refused: unexpected receipt " + number));
    }
    private void require(boolean valid, String message) {
        if (!valid) throw new BusinessException("Correction refused: " + message);
    }
    private void note(Receipt receipt, String note) {
        receipt.setDescription((receipt.getDescription() == null ? "" : receipt.getDescription() + " | ") + note);
    }
}
