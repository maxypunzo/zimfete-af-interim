package zw.co.zimfete.afs.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/** A deposit changed project; no new receipt or movement of cash is created. */
@Entity
public class ReceiptAllocationChange {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(optional = false) private Receipt receipt;
    @ManyToOne private Project fromProject;
    @ManyToOne(optional = false) private Project toProject;
    @Column(length = 1000) private String fromLabel;
    @Column(length = 1000) private String toLabel;
    @Column(nullable = false, precision = 14, scale = 2) private BigDecimal amount;
    @Column(nullable = false, length = 1000) private String reason;
    private String changedBy;
    private LocalDateTime changedAt;

    protected ReceiptAllocationChange() { }
    public ReceiptAllocationChange(Receipt receipt, Project from, Project to, String reason, String actor) {
        this.receipt = receipt; this.fromProject = from; this.toProject = to;
        this.fromLabel = from == null ? "Unallocated" : from.getLabel(); this.toLabel = to.getLabel();
        this.amount = receipt.getAmount(); this.reason = reason; this.changedBy = actor;
        this.changedAt = LocalDateTime.now();
    }
    public Long getId() { return id; }
    public Receipt getReceipt() { return receipt; }
    public Project getFromProject() { return fromProject; }
    public Project getToProject() { return toProject; }
    public String getFromLabel() { return fromLabel; }
    public String getToLabel() { return toLabel; }
    public BigDecimal getAmount() { return amount; }
    public String getReason() { return reason; }
    public String getChangedBy() { return changedBy; }
    public LocalDateTime getChangedAt() { return changedAt; }
}
