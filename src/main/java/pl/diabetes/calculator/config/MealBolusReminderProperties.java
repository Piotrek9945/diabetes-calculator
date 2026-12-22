package pl.diabetes.calculator.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** Reminder about a missing manual bolus ({@code meal-bolus-reminder.*}, used by {@code scheduler.MealBolusReminder}). */
@Data
@Component
@ConfigurationProperties(prefix = "meal-bolus-reminder")
public class MealBolusReminderProperties {

    private boolean enabled = true;
    /** Time from the last added meal to the reminder. */
    private Duration delay = Duration.ofMinutes(5);
    /** No reminder (and no "Podaj" in the replies) when the dose now is below this, IU. */
    private double minDose = 0.5;
    /**
     * When the first check is blocked by a glucose rule (or Nightscout could not be read), it is repeated every
     * {@code dueCheckInterval} until this long after the newest meal (rule chosen 15.12.2026, AD-20).
     */
    private Duration dueUntil = Duration.ofMinutes(60);
    /** The repeat interval (the CGM reading interval). */
    private Duration dueCheckInterval = Duration.ofMinutes(5);
    /** Foods (matched case-insensitively as a part of the name) that need no bolus: no timer, not in the message. */
    private List<String> ignoredFoodNames = new ArrayList<>(List.of("tabletka z glukozą"));
}
