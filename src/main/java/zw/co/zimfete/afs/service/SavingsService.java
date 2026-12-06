package zw.co.zimfete.afs.service;

import java.math.*;
import java.time.*;
import java.util.*;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import zw.co.zimfete.afs.domain.*;
import zw.co.zimfete.afs.repo.*;

@Service
@Transactional
public class SavingsService {
    private final SavingsAccountRepository accounts;
    private final SavingsEntryRepository entries;
    private final SavingsNoticeRepository notices;
    private final ClientRepository clients;
    private final ReceiptRepository receipts;
    private final ReceiptPaymentRepository payments;
    private final BranchRepository branches;
    private final AssetAccountRepository assetAccounts;
    private final StatusService status;
    private final EntityManager em;
    public SavingsService(SavingsAccountRepository accounts, SavingsEntryRepository entries, SavingsNoticeRepository notices,
            ClientRepository clients, ReceiptRepository receipts, ReceiptPaymentRepository payments,
            BranchRepository branches, AssetAccountRepository assetAccounts, StatusService status, EntityManager em) {
        this.accounts=accounts; this.entries=entries; this.notices=notices; this.clients=clients; this.receipts=receipts;
        this.payments=payments; this.branches=branches; this.assetAccounts=assetAccounts; this.status=status; this.em=em;
    }
    public SavingsAccount open(Long clientId, LocalDate date) {
        Client c = clients.findById(clientId).orElseThrow(() -> new BusinessException("Client not found."));
        branches.lockForReturn(c.getBranch().getId()).orElseThrow();
        if (accounts.findByClientId(clientId).isPresent()) throw new BusinessException("This client already has a savings account.");
        if (c.getCategory() == null || !c.getCategory().isVeteranCommunity())
            throw new BusinessException("Choose the client's veteran community category before opening savings.");
        date(date);
        SavingsAccount a = new SavingsAccount(); a.setClient(c); a.setBranch(c.getBranch()); a.setOpenedDate(date);
        return accounts.saveAndFlush(a);
    }
    @Transactional(readOnly = true)
    public SavingsCalculator.Balance balance(Long id, LocalDate asOf) {
        SavingsAccount a = accounts.findById(id).orElseThrow(() -> new BusinessException("Savings account not found."));
        return SavingsCalculator.calculate(entries.findByAccountIdOrderByDateAscIdAsc(id), asOf, a.getCycleRate());
    }
    public SavingsEntry deposit(Long id, BigDecimal amount, String number, LocalDate date, String method, String actor) {
        SavingsAccount a = locked(id); money(amount); chronology(a,date);
        amount=amount.setScale(2);
        number = text(number, "Physical receipt number");
        if (number.length()>255) throw new BusinessException("Receipt number is too long.");
        branches.lockForReturn(a.getBranch().getId()).orElseThrow();
        if (payments.existsByBranchIdAndNumberKey(a.getBranch().getId(), number.toUpperCase(Locale.ROOT))
                || receipts.existsByBranchIdAndReceiptNoIgnoreCase(a.getBranch().getId(), number))
            throw new BusinessException("That receipt number is already in use at this branch.");
        ReceiptPayment header = payments.saveAndFlush(new ReceiptPayment(a.getBranch(),number,amount));
        Receipt r = new Receipt(); r.setPayment(header); r.setSavingsAccount(a); r.setBranch(a.getBranch());
        r.setClient(a.getClient()); r.setType(ReceiptType.SAVINGS_DEPOSIT); r.setReceiptNo(number);
        r.setReceiptDate(date); r.setAmount(amount); r.setPaymentMethod(text(method,"Payment method")); r.setCapturedBy(actor);
        receipts.saveAndFlush(r); header.getAllocations().add(r);
        return entry(a,date,SavingsEntry.Kind.DEPOSIT,amount,number,"Cash savings deposit",actor,r,null);
    }
    public SavingsEntry transfer(Long id, Long receiptId, String reason, boolean surveyNotDone, String actor) {
        SavingsAccount a = locked(id);
        Receipt r = receipts.findById(receiptId).orElseThrow(() -> new BusinessException("Receipt not found."));
        if (r.getAccount() == null) throw new BusinessException("Choose an asset finance deposit with a verified account.");
        assetAccounts.findForPayment(r.getAccount().getId()).orElseThrow();
        receipts.flush(); ReceiptLocks.lock(r,em);
        if (!r.isAllocatableDeposit() || r.getClient() == null || !r.getClient().getId().equals(a.getClient().getId()))
            throw new BusinessException("Choose this client's available asset deposit. Fees, repayments, balances brought forward and previously transferred receipts cannot be moved.");
        Project p = r.getProject();
        if (p != null) {
            em.refresh(p);
            if (p.isLoanStarted() || p.getProjectStartDate() != null ||
                    !(p.getStatus()==ProjectStatus.SAVING || p.getStatus()==ProjectStatus.THRESHOLD_MET || p.getStatus()==ProjectStatus.CANCELLED))
                throw new BusinessException("Only an unused deposit on an unapproved, unstarted project can move to savings.");
            if (p.getAssetType()==AssetType.WATER_SURVEY && (!surveyNotDone || r.getPaymentTotal().compareTo(r.getAmount())!=0))
                throw new BusinessException("Only the full water survey receipt can move; confirm that the survey has not been carried out.");
        }
        chronology(a,LocalDate.now());
        if (r.getReceiptDate().isAfter(LocalDate.now())) throw new BusinessException("Future receipts cannot be transferred.");
        r.setTransferredToSavings(true); receipts.saveAndFlush(r);
        SavingsEntry saved = entry(a,LocalDate.now(),SavingsEntry.Kind.ASSET_TRANSFER,r.getAmount(),r.getReceiptNo(),
                text(reason,"Client instruction / reason"),actor,r,null);
        if (p != null) status.recalcProject(p);
        return saved;
    }
    public SavingsNotice notice(Long id, SavingsNotice.Mode mode, BigDecimal amount, int days, String reason, String actor) {
        SavingsAccount a = locked(id);
        if (mode == null || days < 7 || days > 14) throw new BusinessException("Choose a withdrawal type and an approved notice period of 7 to 14 days.");
        if (notices.findByAccountIdOrderByIdDesc(id).stream().anyMatch(SavingsNotice::isPending))
            throw new BusinessException("Pay or cancel the existing notice before recording another.");
        var b = balance(id,LocalDate.now());
        BigDecimal requested = mode==SavingsNotice.Mode.ALL ? b.getTotal() : amount;
        money(requested);
        if (requested.compareTo(mode==SavingsNotice.Mode.INTEREST ? b.interest() : b.getTotal()) > 0)
            throw new BusinessException("The requested amount exceeds the available " + (mode==SavingsNotice.Mode.INTEREST ? "interest." : "balance."));
        SavingsNotice n = new SavingsNotice(); n.setAccount(a); n.setMode(mode); n.setNoticeDate(LocalDate.now());
        n.setNoticeDays(days); n.setRequestedAmount(requested); n.setReason(text(reason,"Decision / client instruction"));
        n.setApprovedBy(actor); return notices.saveAndFlush(n);
    }
    public void cancelNotice(Long id, Long noticeId, String actor) {
        locked(id); SavingsNotice n = ownNotice(id,noticeId);
        if (!n.isPending()) throw new BusinessException("This notice is no longer pending.");
        n.cancel(actor);
    }
    public SavingsEntry pay(Long id, Long noticeId, String reference, String actor) {
        SavingsAccount a = locked(id); SavingsNotice n = ownNotice(id,noticeId);
        if (!n.isPending() || LocalDate.now().isBefore(n.getDueDate()))
            throw new BusinessException("This notice is not due for payment or has already been paid/cancelled.");
        branches.lockForReturn(a.getBranch().getId()).orElseThrow();
        reference = text(reference,"Withdrawal voucher / bank reference");
        if (reference.length()>255) throw new BusinessException("Withdrawal reference is too long.");
        if (entries.existsByBranchIdAndReferenceIgnoreCaseAndKind(a.getBranch().getId(),reference,SavingsEntry.Kind.WITHDRAWAL))
            throw new BusinessException("That withdrawal reference already exists at this branch.");
        var b = balance(id,LocalDate.now());
        BigDecimal amount = n.getMode()==SavingsNotice.Mode.ALL ? b.getTotal() : n.getRequestedAmount();
        money(amount);
        if (amount.compareTo(n.getMode()==SavingsNotice.Mode.INTEREST ? b.interest() : b.getTotal()) > 0)
            throw new BusinessException("The available balance no longer covers this notice.");
        BigDecimal interest = amount.min(b.interest());
        SavingsEntry e = entry(a,LocalDate.now(),SavingsEntry.Kind.WITHDRAWAL,amount,reference,n.getReason(),actor,null,interest);
        n.setPayment(e); return e;
    }
    public void close(Long id) {
        SavingsAccount a = locked(id);
        if (balance(id,LocalDate.now()).getTotal().signum()!=0 || notices.findByAccountIdOrderByIdDesc(id).stream().anyMatch(SavingsNotice::isPending))
            throw new BusinessException("Pay the balance and resolve pending notices before closing.");
        a.setClosed(true);
    }
    public void correctToday(Long id,Long entryId,String reason,String actor) {
        SavingsAccount a=locked(id);
        var list=entries.findByAccountIdOrderByDateAscIdAsc(id).stream().filter(e -> !e.isReversed()).toList();
        SavingsEntry e=entries.findById(entryId).orElseThrow(() -> new BusinessException("Savings entry not found."));
        if (!e.getAccount().getId().equals(id) || e.isReversed() || e.getKind()==SavingsEntry.Kind.WITHDRAWAL
                || !e.getDate().equals(LocalDate.now()) || list.isEmpty() || !list.get(list.size()-1).getId().equals(entryId))
            throw new BusinessException("Only today's latest deposit or transfer can be corrected here. Older entries or paid withdrawals need a reviewed correction.");
        if (notices.findByAccountIdOrderByIdDesc(id).stream().anyMatch(SavingsNotice::isPending))
            throw new BusinessException("Cancel the pending notice before correcting this entry.");
        reason=text(reason,"Correction reason");
        Receipt r=e.getReceipt();
        if (e.getKind()==SavingsEntry.Kind.ASSET_TRANSFER) {
            assetAccounts.findForPayment(r.getAccount().getId()).orElseThrow();
            receipts.flush(); ReceiptLocks.lock(r,em);
            Project p=r.getProject();
            if (p!=null) {
                em.refresh(p);
                if (p.isLoanStarted() || p.getProjectStartDate()!=null || !(p.getStatus()==ProjectStatus.SAVING || p.getStatus()==ProjectStatus.THRESHOLD_MET || p.getStatus()==ProjectStatus.CANCELLED))
                    throw new BusinessException("Review the source project's approval or loan before returning this transfer.");
            }
            r.setTransferredToSavings(false); receipts.saveAndFlush(r);
            if (p!=null) status.recalcProject(p);
        } else {
            r.setReversed(true); r.setDescription("Savings capture corrected by "+actor+": "+reason);
            receipts.saveAndFlush(r);
        }
        e.reverse(reason,actor);
    }
    public void reopen(Long id) {
        SavingsAccount a=accounts.lock(id).orElseThrow(() -> new BusinessException("Savings account not found."));
        a.setClosed(false);
    }
    private SavingsNotice ownNotice(Long id, Long noticeId) {
        SavingsNotice n=notices.findById(noticeId).orElseThrow(() -> new BusinessException("Notice not found."));
        if (!n.getAccount().getId().equals(id)) throw new BusinessException("Notice belongs to another account.");
        return n;
    }
    private SavingsAccount locked(Long id) {
        SavingsAccount a=accounts.lock(id).orElseThrow(() -> new BusinessException("Savings account not found."));
        if (a.isClosed()) throw new BusinessException("Savings account is closed.");
        return a;
    }
    private void chronology(SavingsAccount a, LocalDate date) {
        date(date);
        if (date.isBefore(a.getOpenedDate())) throw new BusinessException("Payment date cannot precede savings account opening.");
        var list=entries.findByAccountIdOrderByDateAscIdAsc(a.getId());
        if (!list.isEmpty() && date.isBefore(list.get(list.size()-1).getDate()))
            throw new BusinessException("This would backdate a savings movement before existing transactions. Review the statement first.");
    }
    private SavingsEntry entry(SavingsAccount a,LocalDate date,SavingsEntry.Kind kind,BigDecimal amount,String ref,
            String reason,String actor,Receipt receipt,BigDecimal interest) {
        SavingsEntry e=new SavingsEntry(); e.setAccount(a); e.setBranch(a.getBranch()); e.setDate(date); e.setKind(kind);
        e.setAmount(amount.setScale(2)); e.setReference(ref); e.setReason(reason); e.setActor(actor);
        e.setReceipt(receipt); e.setInterestPart(interest); return entries.saveAndFlush(e);
    }
    private static void date(LocalDate date) {
        if (date==null || date.isAfter(LocalDate.now()) || date.isBefore(LocalDate.of(2000,1,1)))
            throw new BusinessException("Enter a date from 2000 through today.");
    }
    private static void money(BigDecimal amount) {
        if (amount==null || amount.signum()<=0 || amount.compareTo(new BigDecimal("999999999999.99"))>0)
            throw new BusinessException("Enter a positive amount within the supported limit.");
        try { amount.setScale(2,RoundingMode.UNNECESSARY); }
        catch (ArithmeticException e) { throw new BusinessException("Amounts must use at most two decimal places."); }
    }
    private static String text(String value,String field) {
        if (value==null || value.isBlank() || value.trim().length()>1000) throw new BusinessException(field+" is required (up to 1000 characters).");
        return value.trim();
    }
}
