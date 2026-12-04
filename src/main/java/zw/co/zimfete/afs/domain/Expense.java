package zw.co.zimfete.afs.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;

/** Expenditure paid out at a branch (the "expenditure" side of the daily report). */
@Entity
public class Expense {
    public static final String[] CATEGORIES = {
            "Airtime & travel", "Workshops", "Transport", "Stationery & printing", "Bank charges", "Refreshments",
            "Allowances", "Rent & utilities", "Repairs & maintenance", "Assessment / site visit", "Other"
    };

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private LocalDate expenseDate;

    @ManyToOne(optional = false)
    private Branch branch;

    @Column(nullable = false)
    private String category;

    private String description;
    private String payee;
    private String voucherNo;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    private String capturedBy;
    private String source = "MANUAL";

    /**
     * Funds paid out to a project (old cash book "Loan (projects)"): reported as outflow with disbursements,
     * not as operating expenditure.
     */
    private Boolean projectDisbursement = Boolean.FALSE;
    private Boolean reviewRequired = Boolean.FALSE;
    private LocalDate reportDate;
    @Column(length = 1000) private String reviewNotes;

    public Long getId() { return id; }
    public boolean isReviewRequired() { return Boolean.TRUE.equals(reviewRequired); }
    public void setReviewRequired(boolean value) { reviewRequired = value; }
    public LocalDate getReportDate() { return reportDate; }
    public void setReportDate(LocalDate value) { reportDate = value; }
    public String getReviewNotes() { return reviewNotes; }
    public void setReviewNotes(String value) { reviewNotes = value; }
    public LocalDate getExpenseDate() { return expenseDate; }
    public void setExpenseDate(LocalDate expenseDate) { this.expenseDate = expenseDate; }
    public Branch getBranch() { return branch; }
    public void setBranch(Branch branch) { this.branch = branch; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getPayee() { return payee; }
    public void setPayee(String payee) { this.payee = payee; }
    public String getVoucherNo() { return voucherNo; }
    public void setVoucherNo(String voucherNo) { this.voucherNo = voucherNo; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }
    public String getCapturedBy() { return capturedBy; }
    public void setCapturedBy(String capturedBy) { this.capturedBy = capturedBy; }
    public boolean isProjectDisbursement() { return Boolean.TRUE.equals(projectDisbursement); }
    public void setProjectDisbursement(boolean projectDisbursement) { this.projectDisbursement = projectDisbursement; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
}
