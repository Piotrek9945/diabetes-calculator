package pl.diabetes.calculator.bolus;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * The context-aware meal bolus ({@code meal-bolus.*}, {@link BolusCalculator}, docs §8.2 and the plan
 * {@code docs/superpowers/plans/2026-12-11-meal-bolus.md}). The weekly report tunes the fractions and the IOB weight
 * ({@code report.metrics.BolusCalibrationAnalyzer}).
 */
@Data
@Component
@ConfigurationProperties(prefix = "meal-bolus")
public class MealBolusProperties {

    /** The replies give the context-aware dose; false = no dose in the replies and no reminder dose (AD-20). */
    private boolean enabled = true;
    /** Part of {@code carbs / ICR} given at once per meal window; the loop's SMB/UAM gives the rest if needed. */
    private double fractionBreakfast = 0.9;
    private double fractionLunch = 0.9;
    private double fractionDinner = 0.9;
    private double fractionLate = 0.9;
    /** Part of the insulin on board (bolus IOB + basal IOB, AD-20) taken off the dose; the balance needs 1.0. */
    private double iobWeight = 1.0;
    /** The 15-minute CGM change is projected this far ahead for the trend term and the predicted glucose. */
    private int trendHorizonMinutes = 30;
    /** Largest projected change (mg/dl) the trend term uses, either way. */
    private double trendCap = 60;
    /** Older CGM readings or loop runs are not used. */
    private int maxBgAgeMinutes = 12;
    private int maxLoopAgeMinutes = 15;
    /** No bolus now below this glucose or below {@code predictedLow} predicted in {@code trendHorizonMinutes}. */
    private double noBolusBelow = 80;
    private double predictedLow = 70;
    /** Glucose below this and falling: the dose times {@code fallingFactor}. */
    private double fallingBelow = 100;
    private double fallingFactor = 0.7;
    /** The proposal is at most {@code carbs / ICR} times this. */
    private double capFactor = 1.3;
    /**
     * A submission whose own carbs need more than this (U, carbs / IC of the current profile) is rejected before
     * anything is saved or sent: a typo in the amount (20.12.2026: 4714 g of pizza, 742 IU) must not reach AAPS.
     * Without a profile (IC unknown) the meal is added. 0 = no limit.
     */
    private double maxMealDose = 30;
    /**
     * Correction and trend use the loop's 24-hour average ISF ({@code isfMgdlForCarbs}, what the AAPS bolus wizard
     * uses) instead of the ISF of the newest loop run. With Dynamic ISF the newest run's ISF falls 2-2.5 times at high
     * glucose, which made the correction that much larger than in AAPS (AD-19). False, or no average sent: the newest
     * run's ISF.
     */
    private boolean averageIsfForCorrection = true;
    /**
     * Activity: steps of the last hour ({@link StepsService}, the phone's Health Connect sensor in Home Assistant)
     * lower the meal part: from {@code stepsLow} × {@code activityFactorLow}, from {@code stepsHigh} ×
     * {@code activityFactorHigh}. Not when the loop's target is at least {@code activityTargetFrom} (Activity temp
     * target: the loop already gives less).
     */
    private boolean activityEnabled = true;
    private String stepsEntity = "sensor.sm_g990b2_daily_steps";
    /** An older sensor report counts as missing ("brak: kroki"). */
    private int stepsMaxAgeMinutes = 30;
    private int stepsLow = 2000;
    private int stepsHigh = 4000;
    private double activityFactorLow = 0.9;
    private double activityFactorHigh = 0.8;
    private double activityTargetFrom = 140;

    /** The fraction of the meal window ({@code MealImpactAnalyzer.window}: śniadanie, obiad, kolacja, późno). */
    public double fractionFor(String window) {
        return switch (window) {
            case "śniadanie" -> fractionBreakfast;
            case "obiad" -> fractionLunch;
            case "kolacja" -> fractionDinner;
            default -> fractionLate;
        };
    }
}
