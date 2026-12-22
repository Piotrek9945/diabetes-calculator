package pl.diabetes.calculator.injection;

import jakarta.persistence.*;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table
@Data
public class Injection {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;
    private int index;
    private Area area;
    private InjectionType injectionType = InjectionType.INFUSION_SET;
    /** Stored by name (the column was an ordinal before the problem list changed). */
    @Enumerated(EnumType.STRING)
    private InfusionSetProblem problem = InfusionSetProblem.NORMALLY_USED;
    /** Description typed by the owner; only for {@link InfusionSetProblem#CUSTOM}. */
    private String problemText;
    /** Days the site stays blocked because of a {@link InfusionSetProblem#CUSTOM} problem; null or 0 means no block. */
    private Integer problemBlockDays;
    private LocalDateTime date = LocalDateTime.now();
    private Integer avgGlucose;

    public Injection(RecentlySuggestedLocation recentlySuggestedLocation, InjectionType injectionType) {
        this.area = recentlySuggestedLocation.area();
        this.index = recentlySuggestedLocation.index();
        this.injectionType = injectionType;
    }

    public Injection(RecentlySuggestedLocation recentlySuggestedLocation) {
        this(recentlySuggestedLocation, InjectionType.INFUSION_SET);
    }

    public Injection() {
    }
}
