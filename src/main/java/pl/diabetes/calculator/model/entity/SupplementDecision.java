package pl.diabetes.calculator.model.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

import java.time.LocalDate;
import java.util.UUID;

/**
 * What the user decided about a monthly report's supplement recommendation: takes it, declined it or will decide
 * later. The next reports read it so they know a recommendation was not followed, and why.
 */
@Entity
@Table
@Data
public class SupplementDecision {

    public static final String TAKING = "TAKING";
    public static final String DECLINED = "DECLINED";
    public static final String LATER = "LATER";

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;
    /** The {@link MonthlyHealthReport} that recommended it. */
    private UUID reportId;
    /** The recommendation's {@code name}. */
    private String recommendationName;
    private String nutrient;
    /** {@link #TAKING}, {@link #DECLINED} or {@link #LATER}. */
    private String decision;
    private String reason;
    private LocalDate date;
    /** The supplement period started from it, for {@link #TAKING}. */
    private UUID supplementId;
}
