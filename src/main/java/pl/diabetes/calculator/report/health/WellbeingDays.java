package pl.diabetes.calculator.report.health;

import pl.diabetes.calculator.model.entity.WellbeingCheckin;

import java.time.LocalDate;
import java.util.List;

/** Day-level view of the weekly wellbeing check-ins: the "worse days" the owner ticked. */
public final class WellbeingDays {

    private WellbeingDays() {
    }

    /**
     * @return null when no check-in covers the day (unknown, not "not worse"), else whether it is one of the ticked
     * worse days
     */
    public static Boolean worseDay(List<WellbeingCheckin> checkins, LocalDate day) {
        if (checkins == null) {
            return null;
        }
        for (WellbeingCheckin c : checkins) {
            if (!day.isBefore(c.getWeekStart()) && !day.isAfter(c.weekEnd())) {
                return c.getWorseDays() != null && c.getWorseDays()
                                                    .contains(day);
            }
        }
        return null;
    }
}
