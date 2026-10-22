package zw.co.zimfete.afs.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** One physical payment. Receipt rows are its allocations, never additional cash. */
@Entity
@Table(uniqueConstraints = @UniqueConstraint(columnNames = {"branch_id", "number_key"}))
public class ReceiptPayment {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(optional = false)
    private Branch branch;
    @Column(name = "number_key", nullable = false)
    private String numberKey;
    @Column(nullable = false)
    private String receiptNo;
    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal total;
    /** An incorrectly numbered header remains reserved and auditable after correction. */
    @ManyToOne
    private ReceiptPayment supersededBy;
    private String correctionNote;
    public ReceiptPayment getSupersededBy() { return supersededBy; }
    public String getCorrectionNote() { return correctionNote; }
    public void supersedeWith(ReceiptPayment payment, String note) {
        supersededBy = payment;
        correctionNote = note;
    }
    @OneToMany(mappedBy = "payment") @OrderBy("id asc")
    private List<Receipt> allocations = new ArrayList<>();

    public ReceiptPayment() { }
    public ReceiptPayment(Branch branch, String number, BigDecimal total) {
        this.branch = branch;
        this.receiptNo = number;
        this.numberKey = number.trim().toUpperCase(Locale.ROOT);
        this.total = total;
    }
    /** Keep the cancelled payment and its original number, but free its active reservation. */
    public void releaseCancelledNumber() {
        if (id == null || supersededBy != null || allocations.isEmpty()
                || allocations.stream().anyMatch(r -> !r.isReversed()))
            throw new IllegalStateException("Only a fully reversed payment can release its receipt number.");
        numberKey = "REVERSED:" + id + ":" + java.util.UUID.randomUUID();
    }
    public Long getId() { return id; }
    public Branch getBranch() { return branch; }
    public String getReceiptNo() { return receiptNo; }
    public BigDecimal getTotal() { return total; }
    public void setTotal(BigDecimal total) { this.total = total; }
    public List<Receipt> getAllocations() { return allocations; }
}
