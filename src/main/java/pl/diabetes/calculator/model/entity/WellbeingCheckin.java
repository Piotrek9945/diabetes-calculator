package pl.diabetes.calculator.model.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Data;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The weekly wellbeing check-in ("Samopoczucie"), one per calendar week (Monday-Sunday): WHO-5 (5 items 0-5, recall
 * adapted to one week), four 0-10 self-ratings, diabetes distress sources and event tags (codes from
 * {@code WellbeingCodes}), the worse days of the week and a note. Both AI reports read it.
 */
@Entity
@Table(uniqueConstraints = @UniqueConstraint(columnNames = "week_start"))
@Data
public class WellbeingCheckin {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;
    /** Monday of the week. */
    @Column(name = "week_start", nullable = false)
    private LocalDate weekStart;
    /** The five WHO-5 answers, 0 "nigdy" … 5 "cały czas". */
    @JdbcTypeCode(SqlTypes.ARRAY)
    private List<Integer> who5 = new ArrayList<>();
    /** 0-10. */
    private Integer stress;
    private Integer energy;
    private Integer sleepQuality;
    private Integer diabetesBurden;
    @JdbcTypeCode(SqlTypes.ARRAY)
    private List<String> distressSources = new ArrayList<>();
    @JdbcTypeCode(SqlTypes.ARRAY)
    private List<String> tags = new ArrayList<>();
    @JdbcTypeCode(SqlTypes.ARRAY)
    private List<LocalDate> worseDays = new ArrayList<>();
    @Column(length = 500)
    private String note;
    private Instant createdAt = Instant.now();
    private Instant updatedAt;

    /** WHO-5 percentage score: sum × 4 (0-100). */
    public int who5Score() {
        return who5 == null ? 0 : who5.stream()
                                      .mapToInt(Integer::intValue)
                                      .sum() * 4;
    }

    public LocalDate weekEnd() {
        return weekStart.plusDays(6);
    }
}
