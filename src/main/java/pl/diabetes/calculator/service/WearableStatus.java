package pl.diabetes.calculator.service;

import pl.diabetes.calculator.model.WearableHour;
import pl.diabetes.calculator.model.entity.WearableDaily;
import pl.diabetes.calculator.report.metrics.ActivityByHour;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Freshness of the watch data for the phone app's "Inne" tab.
 *
 * @param lastSync             when the phone app last sent data (newest {@code phoneSyncedAt}, else newest
 *                             {@code updatedAt} for rows from before that column); null without rows
 * @param lastHourlyStepsDate  newest day whose hours carry real steps (not a daily total spread evenly); null if none
 */
public record WearableStatus(Instant lastSync, LocalDate lastHourlyStepsDate) {

    public static WearableStatus of(List<WearableDaily> rows) {
        Instant phone = null;
        Instant updated = null;
        LocalDate hourly = null;
        for (WearableDaily r : rows) {
            phone = later(phone, r.getPhoneSyncedAt());
            updated = later(updated, r.getUpdatedAt());
            boolean hasSteps = WearableHour.parse(r.getHours())
                                           .stream()
                                           .anyMatch(h -> h.steps() != null);
            if (hasSteps && !ActivityByHour.flatSteps(r) && (hourly == null || r.getDate()
                                                                                 .isAfter(hourly))) {
                hourly = r.getDate();
            }
        }
        return new WearableStatus(phone != null ? phone : updated, hourly);
    }

    private static Instant later(Instant a, Instant b) {
        if (a == null) {
            return b;
        }
        return b != null && b.isAfter(a) ? b : a;
    }
}
