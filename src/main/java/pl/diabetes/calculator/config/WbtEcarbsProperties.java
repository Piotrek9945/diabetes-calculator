package pl.diabetes.calculator.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * How a meal's WBT go to AndroidAPS as extended carbs ({@code wbt-ecarbs.*}, used by
 * {@code equivalent.calculator.ExtendedCarbsPlanner}). See docs §8.2 and AD-15.
 */
@Data
@Component
@ConfigurationProperties(prefix = "wbt-ecarbs")
public class WbtEcarbsProperties {

    /** Kcal per gram of extended carbs at 100%: 1 WBT = 100 kcal = 10 g. */
    public static final double FULL_KCAL_PER_GRAM = 10;

    /** Meal size the {@code factor} is set for; the factor rises by {@code perWbt} per WBT above it. */
    public static final double PIVOT_WBT = 2;

    /**
     * Part of the WBT sent for a reference meal ({@link #PIVOT_WBT} WBT, at least {@code carbRef} g of carbs):
     * grams = WBT × 10 × factor of the meal ({@link #factorFor}). 0 sends no extended carbs.
     */
    private double factor = 0.5;
    /** Change of the factor per WBT above (below) {@link #PIVOT_WBT}: fat/protein act more than linearly with size. */
    private double perWbt = 0.05;
    /** Added to the factor of a meal without carbs, in proportion below {@code carbRef} (protein in a low-carb meal). */
    private double lowCarb = 0.1;
    /** Carbs (g) from which a meal gets no low-carb addition. */
    private double carbRef = 30;
    /** The meal's factor stays within these limits. */
    private double minFactor = 0.3;
    private double maxFactor = 0.7;
    /** Start of the extended carbs, counted from the first food of the meal. */
    private Duration startDelay = Duration.ofMinutes(60);
    /** Meals with fewer WBT send no extended carbs. */
    private double minWbt = 1.0;
    /** Duration = base + per WBT × WBT minutes, at least base + per WBT, at most max. */
    private int baseMinutes = 120;
    private int minutesPerWbt = 60;
    private int maxMinutes = 360;
    /** First day of these rules; extended carbs before it were sent at 100%. */
    private LocalDate since = LocalDate.of(2026, 12, 11);

    /** Part of the WBT sent for a meal with these WBT and carbs (g); 0 when extended carbs are off. */
    public double factorFor(double wbt, double carbs) {
        if (factor <= 0) {
            return 0;
        }
        double value = factor + perWbt * (wbt - PIVOT_WBT) + lowCarb * lowCarbShare(carbs);
        return Math.min(maxFactor, Math.max(minFactor, value));
    }

    /** 1 for a meal without carbs, 0 from {@code carbRef} g up. */
    public double lowCarbShare(double carbs) {
        return carbRef <= 0 ? 0 : Math.max(0, 1 - Math.max(0, carbs) / carbRef);
    }

    /**
     * Kcal one gram of extended carbs stands for, for an entry at the given time whose note has no WBT
     * ({@code ExtendedCarbsPlan#noteLine}). Since {@code since} it is an estimate from the reference factor: the
     * factor of each meal varies.
     */
    public double kcalPerGram(Instant at, ZoneId zone) {
        boolean current = !at.atZone(zone)
                             .toLocalDate()
                             .isBefore(since);
        return current && factor > 0 ? FULL_KCAL_PER_GRAM / factor : FULL_KCAL_PER_GRAM;
    }
}
