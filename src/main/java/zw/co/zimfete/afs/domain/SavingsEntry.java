package zw.co.zimfete.afs.domain;

import jakarta.persistence.*;
import java.time.*;
import java.math.BigDecimal;

/** Immutable principal movement. Interest is derived from dated deposits and paid withdrawals. */
@Entity
public class SavingsEntry {
    public enum Kind { DEPOSIT, ASSET_TRANSFER, WITHDRAWAL }
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(optional = false) private SavingsAccount account;
    @ManyToOne(optional = false) private Branch branch;
    @Column(name="entry_date", nullable = false) private LocalDate date;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private Kind kind;
    @Column(nullable = false, precision = 14, scale = 2) private BigDecimal amount;
    @Column(precision = 14, scale = 2) private BigDecimal interestPart;
    @ManyToOne private Receipt receipt;
    private String reference;
    @Column(length = 1000) private String reason;
    private String actor;
    private boolean reversed;
    @Column(length=1000) private String reversalReason;
    private String reversedBy;
    private LocalDateTime reversedAt;
    public boolean isReversed() { return reversed; }
    public String getReversalReason() { return reversalReason; }
    public String getReversedBy() { return reversedBy; }
    public LocalDateTime getReversedAt() { return reversedAt; }
    public void reverse(String reason,String actor) {
        reversed=true; reversalReason=reason; reversedBy=actor; reversedAt=LocalDateTime.now();
    }
    private LocalDateTime recordedAt = LocalDateTime.now();
    public Long getId() { return id; }
    public SavingsAccount getAccount() { return account; }
    public void setAccount(SavingsAccount v) { account = v; }
    public Branch getBranch() { return branch; }
    public void setBranch(Branch v) { branch = v; }
    public LocalDate getDate() { return date; }
    public void setDate(LocalDate v) { date = v; }
    public Kind getKind() { return kind; }
    public void setKind(Kind v) { kind = v; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal v) { amount = v; }
    public BigDecimal getInterestPart() { return interestPart; }
    public void setInterestPart(BigDecimal v) { interestPart = v; }
    public Receipt getReceipt() { return receipt; }
    public void setReceipt(Receipt v) { receipt = v; }
    public String getReference() { return reference; }
    public void setReference(String v) { reference = v; }
    public String getReason() { return reason; }
    public void setReason(String v) { reason = v; }
    public String getActor() { return actor; }
    public void setActor(String v) { actor = v; }
    public LocalDateTime getRecordedAt() { return recordedAt; }
}
