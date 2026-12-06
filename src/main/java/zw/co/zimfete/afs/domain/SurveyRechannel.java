package zw.co.zimfete.afs.domain;
import jakarta.persistence.*;
import java.time.LocalDateTime;
@Entity
public class SurveyRechannel {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @OneToOne(optional=false) @JoinColumn(unique=true) private Receipt receipt;
    @ManyToOne(optional=false) private Project destination;
    @Column(length=1000) private String reason;
    private String actor;
    private LocalDateTime recordedAt=LocalDateTime.now();
    public SurveyRechannel() {}
    public SurveyRechannel(Receipt r,Project p,String reason,String actor) {
        receipt=r; destination=p; this.reason=reason; this.actor=actor;
    }
}
