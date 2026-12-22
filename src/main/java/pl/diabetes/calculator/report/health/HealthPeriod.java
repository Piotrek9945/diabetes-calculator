package pl.diabetes.calculator.report.health;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * The period of a monthly health report, local dates inclusive: a calendar month (scheduled run) or the last N days
 * (manual run). {@link #previous()} is the period just before it, for the trend arrows.
 */
public record HealthPeriod(LocalDate from, LocalDate to) {

    private static final List<String> MONTHS = List.of("styczeń", "luty", "marzec", "kwiecień", "maj", "czerwiec",
                                                       "lipiec", "sierpień", "wrzesień", "październik", "listopad",
                                                       "grudzień");

    public static HealthPeriod month(YearMonth month) {
        return new HealthPeriod(month.atDay(1), month.atEndOfMonth());
    }

    /** The calendar month before {@code today}'s month: what the first-Sunday run covers. */
    public static HealthPeriod previousMonth(LocalDate today) {
        return month(YearMonth.from(today)
                              .minusMonths(1));
    }

    /** {@code days} days ending with {@code today}. */
    public static HealthPeriod lastDays(LocalDate today, int days) {
        return new HealthPeriod(today.minusDays(days - 1L), today);
    }

    public int days() {
        return (int) ChronoUnit.DAYS.between(from, to) + 1;
    }

    public boolean isCalendarMonth() {
        return from.getDayOfMonth() == 1 && to.equals(YearMonth.from(from)
                                                               .atEndOfMonth());
    }

    /** The previous calendar month for a month, else the same number of days just before. */
    public HealthPeriod previous() {
        if (isCalendarMonth()) {
            return month(YearMonth.from(from)
                                  .minusMonths(1));
        }
        return new HealthPeriod(from.minusDays(days()), from.minusDays(1));
    }

    public boolean contains(LocalDate date) {
        return date != null && !date.isBefore(from) && !date.isAfter(to);
    }

    public Instant start(ZoneId zone) {
        return from.atStartOfDay(zone)
                   .toInstant();
    }

    /** Start of the day after {@link #to}. */
    public Instant end(ZoneId zone) {
        return to.plusDays(1)
                 .atStartOfDay(zone)
                 .toInstant();
    }

    /** "listopad 2026" for a calendar month, else "2026-11-07 – 2026-12-06". */
    public String label() {
        if (isCalendarMonth()) {
            return MONTHS.get(from.getMonthValue() - 1) + " " + from.getYear();
        }
        return from + " – " + to;
    }
}
