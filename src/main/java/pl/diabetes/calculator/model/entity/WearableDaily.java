package pl.diabetes.calculator.model.entity;

import com.fasterxml.jackson.annotation.JsonRawValue;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;

/**
 * One day of watch data (Galaxy Watch → Samsung Health → Health Connect), sent by the phone app
 * ({@code POST /wearable-daily}), one row per local date. null = no data that day, never 0.
 */
@Entity
@Table
@Data
public class WearableDaily {

    @Id
    private LocalDate date;
    private Integer steps;
    /** Sum of exercise sessions that started that day. */
    private Integer exerciseMinutes;
    /** Sleep of the night before this date (sessions ending 00:00-14:00), awake stages excluded. */
    private Integer sleepMinutes;
    /** Start and end (local clock time) of the longest sleep session of that night. */
    private LocalTime sleepStart;
    private LocalTime sleepEnd;
    /** Minutes per sleep stage over that night's sessions (Samsung Health writes stages). */
    private Integer deepSleepMinutes;
    private Integer remSleepMinutes;
    private Integer lightSleepMinutes;
    private Integer awakeMinutes;
    /** Blood oxygen (%) measured during that night's sleep: mean and lowest reading. */
    private Double spo2Avg;
    private Double spo2Min;
    private Integer restingHeartRate;
    private Integer avgHeartRate;
    /** Mean of the day's readings. */
    private Integer bpSystolic;
    private Integer bpDiastolic;
    private Double weightKg;
    private Double bodyFatPct;
    private Double distanceKm;
    /** Samsung Health's sleep score (0-100) of the night before this date (Samsung Health Data SDK). */
    private Integer sleepScore;
    /** Samsung Health's energy score (0-100) of this date. */
    private Integer energyScore;
    /** Samsung Health activity summary of the day: all and active calories burned (kcal), active time (min). */
    private Integer caloriesTotal;
    private Integer activeCalories;
    private Integer activeMinutes;
    /** Floors climbed that day. */
    private Integer floors;
    /**
     * Steps and heart rate per local clock hour: JSON array of {@link pl.diabetes.calculator.model.WearableHour}
     * (only hours with data); null when the phone sent no hourly data for that day.
     */
    @Column(columnDefinition = "text")
    @JsonRawValue
    private String hours;
    private Instant updatedAt;
    /** When the phone app last sent this day ({@code POST /wearable-daily}); null for rows written before this column. */
    private Instant phoneSyncedAt;
}
