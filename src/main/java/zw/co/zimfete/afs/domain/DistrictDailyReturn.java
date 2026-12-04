package zw.co.zimfete.afs.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;

/** Clerk's declaration; these control totals never create receipts or expenditure. */
@Entity
@Table(uniqueConstraints = @UniqueConstraint(columnNames = {"branch_id", "report_date"}))
public class DistrictDailyReturn {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(optional = false) private Branch branch;
    @Column(name = "report_date", nullable = false) private LocalDate reportDate;
    private LocalDate sourceDate;
    private Integer physicalInquiries;
    private Integer phoneInquiries;
    @Column(precision = 14, scale = 2) private BigDecimal reportedCollections;
    @Column(precision = 14, scale = 2) private BigDecimal reportedExpenditure;
    private String capturedBy;
    @Column(length = 1000) private String notes;
    @Column(length = 4000) private String corrections;
    public Long getId() { return id; }
    public Branch getBranch() { return branch; }
    public void setBranch(Branch value) { branch = value; }
    public LocalDate getReportDate() { return reportDate; }
    public void setReportDate(LocalDate value) { reportDate = value; }
    public LocalDate getSourceDate() { return sourceDate; }
    public void setSourceDate(LocalDate value) { sourceDate = value; }
    public Integer getPhysicalInquiries() { return physicalInquiries; }
    public void setPhysicalInquiries(Integer value) { physicalInquiries = value; }
    public Integer getPhoneInquiries() { return phoneInquiries; }
    public void setPhoneInquiries(Integer value) { phoneInquiries = value; }
    public BigDecimal getReportedCollections() { return reportedCollections; }
    public void setReportedCollections(BigDecimal value) { reportedCollections = value; }
    public BigDecimal getReportedExpenditure() { return reportedExpenditure; }
    public void setReportedExpenditure(BigDecimal value) { reportedExpenditure = value; }
    public String getCapturedBy() { return capturedBy; }
    public void setCapturedBy(String value) { capturedBy = value; }
    public String getNotes() { return notes; }
    public void setNotes(String value) { notes = value; }
    public String getCorrections() { return corrections; }
    public void setCorrections(String value) { corrections = value; }
}
