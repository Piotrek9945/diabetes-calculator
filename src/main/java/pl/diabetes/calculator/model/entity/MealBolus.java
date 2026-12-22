package pl.diabetes.calculator.model.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

import java.time.Instant;
import java.util.UUID;

/**
 * One meal bolus proposal (table {@code meal_bolus}), logged for every submission: its inputs and terms, next to the
 * dose the reply told the user to give. The weekly report will tune {@code meal-bolus.*} from these rows and the
 * meal outcomes (plan {@code docs/superpowers/plans/2026-12-11-meal-bolus.md}). Doses in U, glucose in mg/dl.
 */
@Entity
@Table(name = "meal_bolus")
@Data
public class MealBolus {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;
    private Instant createdAt;
    /** Food names of the submission, joined with ", ". */
    private String foods;
    private String mealWindow;
    private Double carbs;
    /** What the reply said to give: carbs / ICR of the default profile. */
    private Double currentDose;
    private Double proposedDose;
    private Double fullMealDose;
    private Double fraction;
    private Double mealPart;
    private Double correction;
    private Double trend;
    private Double iobPart;
    private Double safetyFactor;
    private String safetyNote;
    private Integer bg;
    private Double delta15;
    private Double iob;
    private Double cob;
    private Double isf;
    private Double targetBg;
    private Double carbRatio;
    private Integer profilePercent;
    /** Inputs that were missing, joined with ", ". */
    private String missing;
    /** Steps in the hour before the dose (Health Connect through Home Assistant); null when unknown. */
    private Integer steps;
    private Double activityFactor;
    /** Carbs the meal part counted (older foods count less, AD-19); null in rows before 2026-12-14. */
    private Double countedCarbs;
    /** SMB taken off the dose, U; null in rows before 2026-12-14. */
    private Double smbPart;
    /** ISF of the correction and the trend; null in rows before 2026-12-14. */
    private Double correctionIsf;
    /** Bolus insulin on board (boluses and SMB on the insulin curve) and the loop's basal IOB, U (from 15.12.2026). */
    private Double bolusIob;
    private Double basalIob;
    /** The loop's 24-hour average ISF (AAPS {@code isfMgdlForCarbs}); null when not sent or before 2026-12-14. */
    private Double averageIsf;
}
