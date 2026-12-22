package pl.diabetes.calculator.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * The watch's snack signal ({@code snack-signal.*}, {@code service.SnackSignalService}, docs §8.5): approximate carbs of
 * a small unlogged snack. Signals of the last {@code window} together may log at most {@code maxGrams}: a misclick
 * would make the loop give SMB for carbs that were never eaten.
 */
@Data
@Component
@ConfigurationProperties(prefix = "snack-signal")
public class SnackSignalProperties {

    private int maxGrams = 30;
    private Duration window = Duration.ofMinutes(60);
    /** The part of the declared grams surely eaten: the offered bolus must be safe for it (AD-26). */
    private double eatenShare = 0.5;
    /** Eating only {@code eatenShare} may bring glucose down to about this, mg/dl. */
    private double safeBg = 80;
    /** A smaller dose is not offered (U). */
    private double minDose = 0.5;
}
