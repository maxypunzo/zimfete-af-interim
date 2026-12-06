package zw.co.zimfete.afs.domain;

import jakarta.persistence.*;
import java.time.*;
import java.math.BigDecimal;

@Entity
public class SavingsNotice {
    public enum Mode { INTEREST, AMOUNT, ALL }
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(optional = false) private SavingsAccount account;
    @Enumerated(EnumType.STRING) private Mode mode;
    private LocalDate noticeDate;
    private int noticeDays;
    @Column(precision = 14, scale = 2) private BigDecimal requestedAmount;
    @Column(length = 1000) private String reason;
    private String approvedBy;
    private LocalDateTime recordedAt = LocalDateTime.now();
    @OneToOne private SavingsEntry payment;
    private boolean cancelled;
    private String cancelledBy;
    public Long getId() { return id; }
    public SavingsAccount getAccount() { return account; }
    public void setAccount(SavingsAccount v) { account = v; }
    public Mode getMode() { return mode; }
    public void setMode(Mode v) { mode = v; }
    public LocalDate getNoticeDate() { return noticeDate; }
    public void setNoticeDate(LocalDate v) { noticeDate = v; }
    public int getNoticeDays() { return noticeDays; }
    public void setNoticeDays(int v) { noticeDays = v; }
    public LocalDate getDueDate() { return noticeDate.plusDays(noticeDays); }
    public BigDecimal getRequestedAmount() { return requestedAmount; }
    public void setRequestedAmount(BigDecimal v) { requestedAmount = v; }
    public String getReason() { return reason; }
    public void setReason(String v) { reason = v; }
    public String getApprovedBy() { return approvedBy; }
    public void setApprovedBy(String v) { approvedBy = v; }
    public SavingsEntry getPayment() { return payment; }
    public void setPayment(SavingsEntry v) { payment = v; }
    public boolean isCancelled() { return cancelled; }
    public void cancel(String actor) { cancelled = true; cancelledBy = actor; }
    public String getCancelledBy() { return cancelledBy; }
    public boolean isPending() { return payment == null && !cancelled; }
    public LocalDateTime getRecordedAt() { return recordedAt; }
}
