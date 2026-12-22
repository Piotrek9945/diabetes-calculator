package pl.diabetes.calculator.report.health;

import pl.diabetes.calculator.model.entity.WearableDaily;
import pl.diabetes.calculator.report.data.ReportData;
import pl.diabetes.calculator.report.metrics.GlucoseMetricsCalculator;
import pl.diabetes.calculator.report.metrics.Stats;
import pl.diabetes.calculator.report.metrics.WearableAnalyzer;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Sleep of the period: length, short nights, bed/wake time and its regularity, weekend shift of the wake time (social
 * jet lag), stages and night SpO2, and nights with a hypo (night 0-6 of the same date). A watch row's date is the
 * morning after the night.
 * <p>
 * Status: no nights → no data; mean &lt; 6 h or more than 40% of nights &lt; 6 h → concern; mean &lt; 7 h (adults need 7-9
 * h, AASM), bedtime SD &gt; 60 min or weekend shift &gt; 90 min → attention; else good.
 */
public final class SleepAnalyzer {

    static final int SHORT_NIGHT_MIN = 360;

    /**
     * @param shortNightsPct    % of nights under 6 h
     * @param weekendWakeShift  mean wake time on Saturday/Sunday minus Monday-Friday, minutes (from 2 nights each)
     * @param deepPct / remPct  share of the asleep time
     * @param hypoNights        nights (0-6) with a hypo of at least 15 min
     * @param hoursOnHypoNights mean sleep on nights with a hypo
     * @param sleepScore        mean Samsung Health sleep score (0-100) of the nights that have one
     */
    public record Sleep(int nights, Double hours, Double previousHours, Integer shortNightsPct, String bedtime,
                        Integer bedtimeSdMin, String wakeTime, Integer weekendWakeShift, Integer deepMinutes,
                        Integer remMinutes, Double deepPct, Double remPct, Integer awakeMinutes, Double spo2Avg,
                        Double spo2Min, int spo2Nights, int hypoNights, Double hoursOnHypoNights,
                        AreaStatus status, Integer sleepScore, Integer previousSleepScore, int sleepScoreNights) {
    }

    private SleepAnalyzer() {
    }

    public static Sleep analyze(HealthData data) {
        List<WearableDaily> rows = data.wearableIn(data.period())
                                       .stream()
                                       .filter(r -> r.getSleepMinutes() != null && r.getSleepMinutes() > 0)
                                       .toList();
        HealthPeriod p = data.period();
        var cur = WearableAnalyzer.period(rows, p.from(), p.to());
        var prev = WearableAnalyzer.period(data.wearableIn(p.previous()), p.previous()
                                                                           .from(), p.previous()
                                                                                     .to());
        int nights = rows.size();
        Integer shortPct = nights == 0 ? null : (int) Math.round(100.0 * rows.stream()
                                                                            .filter(r -> r.getSleepMinutes()
                                                                                    < SHORT_NIGHT_MIN)
                                                                            .count() / nights);
        Double asleep = mean(rows.stream()
                                 .map(r -> r.getSleepMinutes()
                                            .doubleValue())
                                 .toList());
        Integer awake = round(mean(rows.stream()
                                       .map(WearableDaily::getAwakeMinutes)
                                       .filter(Objects::nonNull)
                                       .map(Integer::doubleValue)
                                       .toList()));
        Set<LocalDate> hypo = hypoNights(data.report(), p);
        List<WearableDaily> hypoRows = rows.stream()
                                           .filter(r -> hypo.contains(r.getDate()))
                                           .toList();
        Double hypoHours = mean(hypoRows.stream()
                                        .map(r -> r.getSleepMinutes() / 60.0)
                                        .toList());
        int spo2Nights = (int) rows.stream()
                                   .filter(r -> r.getSpo2Avg() != null)
                                   .count();
        return new Sleep(nights, cur.sleepHours(), prev.sleepHours(), shortPct, cur.bedtime(), cur.bedtimeSdMin(),
                         cur.wakeTime(), weekendShift(rows), cur.deepSleepMinutes(), cur.remSleepMinutes(),
                         share(cur.deepSleepMinutes(), asleep), share(cur.remSleepMinutes(), asleep), awake,
                         cur.spo2Avg(), cur.spo2Min(), spo2Nights, hypo.size(),
                         hypoHours == null ? null : Stats.r1(hypoHours),
                         status(nights, cur.sleepHours(), shortPct, cur.bedtimeSdMin(), weekendShift(rows)),
                         cur.sleepScore(), prev.sleepScore(), (int) rows.stream()
                                                                       .filter(r -> r.getSleepScore() != null)
                                                                       .count());
    }

    static AreaStatus status(int nights, Double hours, Integer shortPct, Integer bedtimeSd, Integer weekendShift) {
        if (nights == 0 || hours == null) {
            return AreaStatus.NO_DATA;
        }
        if (hours < 6 || (shortPct != null && shortPct > 40)) {
            return AreaStatus.CONCERN;
        }
        if (hours < 7 || (bedtimeSd != null && bedtimeSd > 60) || (weekendShift != null
                && Math.abs(weekendShift) > 90)) {
            return AreaStatus.ATTENTION;
        }
        return AreaStatus.GOOD;
    }

    /** Dates whose night (00:00-06:00) had a hypo (&lt; 70 for at least 15 min). */
    static Set<LocalDate> hypoNights(ReportData report, HealthPeriod p) {
        Set<LocalDate> dates = new HashSet<>();
        GlucoseMetricsCalculator.events(report.glucose(), p.start(report.zone())
                                                           .toEpochMilli(), p.end(report.zone())
                                                                             .toEpochMilli(), report.zone())
                                .stream()
                                .filter(e -> e.type()
                                              .equals(GlucoseMetricsCalculator.HYPO))
                                .forEach(e -> {
                                    var t = java.time.Instant.ofEpochMilli(e.startMillis())
                                                             .atZone(report.zone());
                                    if (t.getHour() < 6) {
                                        dates.add(t.toLocalDate());
                                    }
                                });
        return dates;
    }

    private static Integer weekendShift(List<WearableDaily> rows) {
        List<Double> weekend = wake(rows, true);
        List<Double> weekday = wake(rows, false);
        if (weekend.size() < 2 || weekday.size() < 2) {
            return null;
        }
        return (int) Math.round(Stats.mean(weekend) - Stats.mean(weekday));
    }

    private static List<Double> wake(List<WearableDaily> rows, boolean weekend) {
        return rows.stream()
                   .filter(r -> r.getSleepEnd() != null)
                   .filter(r -> (r.getDate()
                                  .getDayOfWeek() == DayOfWeek.SATURDAY || r.getDate()
                                                                            .getDayOfWeek()
                           == DayOfWeek.SUNDAY) == weekend)
                   .map(r -> (double) WearableAnalyzer.fromNoon(r.getSleepEnd()))
                   .toList();
    }

    private static Double share(Integer minutes, Double asleep) {
        return minutes == null || asleep == null || asleep == 0 ? null : Stats.r1(100.0 * minutes / asleep);
    }

    static Double mean(List<Double> values) {
        return values.isEmpty() ? null : Stats.mean(values);
    }

    static Integer round(Double v) {
        return v == null ? null : (int) Math.round(v);
    }
}
