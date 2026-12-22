package pl.diabetes.calculator.model.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * One period of taking a supplement or medication ("Suplementy i leki"). Only the start and end are stored, never
 * single doses; a dose change ends the period and starts a new one, so the history keeps every dose.
 * {@code kind} is a plain string (not {@code @Enumerated}) so new values need no database constraint change.
 */
@Entity
@Table
@Data
public class Supplement {

    public static final String SUPPLEMENT = "SUPPLEMENT";
    public static final String MEDICATION = "MEDICATION";
    /** {@link #source} of a supplement the user added on their own. */
    public static final String OWN = "własny";

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;
    /** {@link #SUPPLEMENT} or {@link #MEDICATION}. */
    private String kind;
    private String name;
    /** Amount per day in {@link #unit}; null when unknown. */
    private Double dose;
    /** µg, IU, mg, g, kaps., tabl., krople, ml... */
    private String unit;
    /** How it is taken, e.g. "1× dziennie do śniadania". */
    private String routine;
    private LocalDate since;
    /** Last day taken; null while active. */
    private LocalDate until;
    private boolean active = true;
    private String note;
    /** {@link #OWN} or "przegląd zdrowia YYYY-MM-DD" when started from a monthly recommendation. */
    private String source;
    private Instant createdAt = Instant.now();

    /** Whole months taken up to {@code until} or {@code today}. */
    @JsonIgnore
    public long monthsTaken(LocalDate today) {
        if (since == null) {
            return 0;
        }
        LocalDate end = until != null ? until : today;
        return Math.max(0, ChronoUnit.MONTHS.between(since, end));
    }
}
