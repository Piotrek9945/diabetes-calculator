package pl.diabetes.calculator.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * The check after a big meal ({@code meal-follow-up.*}, {@code scheduler.MealFollowUp}, {@code bolus.MealFollowUpRule},
 * AD-23): from {@code from} to {@code until} after the newest food of a meal of at least {@code minMealCarbs}, every
 * {@code interval}, a notification with an extra dose when glucose keeps rising and the loop also sees missing insulin.
 * Defaults from a replay of 20 days of CGM and loop runs (18.12.2026).
 */
@Data
@Component
@ConfigurationProperties(prefix = "meal-follow-up")
public class MealFollowUpProperties {

    private boolean enabled = true;
    /** A meal: foods added less than {@code mealGap} apart; it starts the checks from this many carbs, g. */
    private double minMealCarbs = 30;
    private Duration mealGap = Duration.ofMinutes(30);
    /** The checks run from {@code from} to {@code until} (inclusive) after the newest food of the meal. */
    private Duration from = Duration.ofMinutes(60);
    private Duration until = Duration.ofMinutes(120);
    private Duration interval = Duration.ofMinutes(15);
    /** Glucose at least this, mg/dl, ... */
    private double minBg = 140;
    /** ... risen at least this over 15 min ... */
    private double minRise15 = 10;
    /** ... and this over 30 min (a 15-minute wobble after a fall is no rise: 15.12.2026 15:20). */
    private double minRise30 = 20;
    /** No check after a hypo: no reading below {@code lowBg} within {@code noLowWithin} (rebound after treating it). */
    private double lowBg = 70;
    private Duration noLowWithin = Duration.ofHours(3);
    /** The loop must expect at least this (eventualBG) and see missing insulin ({@code insulinReq} > 0). */
    private double minEventualBg = 180;
    /** Carbs still in action (the balance's), g: none left, nothing to follow up (e.g. the meal was undone). */
    private double minCarbsInAction = 10;
    /** The dose (the smaller of the calculator's and the loop's insulinReq) is sent from this, IU. */
    private double minDose = 1.0;
}
