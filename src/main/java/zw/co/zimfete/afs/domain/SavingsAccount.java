package zw.co.zimfete.afs.domain;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.math.BigDecimal;

@Entity
public class SavingsAccount {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @OneToOne(optional = false) @JoinColumn(unique = true) private Client client;
    @ManyToOne(optional = false) private Branch branch;
    @Column(nullable = false) private LocalDate openedDate;
    @Column(nullable = false, precision = 8, scale = 4) private BigDecimal cycleRate = new BigDecimal("0.10");
    private boolean closed;
    public Long getId() { return id; }
    public String getNumber() { return "SAV-" + client.getClientNo(); }
    public Client getClient() { return client; }
    public void setClient(Client value) { client = value; }
    public Branch getBranch() { return branch; }
    public void setBranch(Branch value) { branch = value; }
    public LocalDate getOpenedDate() { return openedDate; }
    public void setOpenedDate(LocalDate value) { openedDate = value; }
    public BigDecimal getCycleRate() { return cycleRate; }
    public boolean isClosed() { return closed; }
    public void setClosed(boolean value) { closed = value; }
}
