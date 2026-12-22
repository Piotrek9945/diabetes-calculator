package pl.diabetes.calculator.report.metrics;

import pl.diabetes.calculator.model.entity.WearableDaily;
import pl.diabetes.calculator.report.data.ReportData;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * Watch data (Health Connect, one row per day) summed up for the report: averages of the report week, the week before
 * and the last 28 days. Days without a value do not count (null, never 0). Blood pressure of the last 28 days also goes
 * into the cardiovascular risk when at least {@link #MIN_BP_DAYS} days have a reading. Bed and wake times are averaged
 * as minutes from noon, so 23:40 and 00:30 give 00:05.
 */
public final class WearableAnalyzer {

    static final int MIN_BP_DAYS = 3;

    /**
     * Averages over the days that have the value; {@code days} = days with any watch data.
     *
     * @param weightKg      last weight in the period
     * @param bodyFatPct    last body fat in the period
     * @param bedtime       mean start of the night's main sleep, "HH:mm"
     * @param bedtimeSdMin  standard deviation of the bedtime in minutes (regularity), from 3 nights
     * @param spo2Min       lowest night reading in the period
     */
    public record Period(String from, String to, int days, Integer steps, Integer exerciseMinutes,
                         Double sleepHours, Integer restingHeartRate, Integer avgHeartRate, Integer bpSystolic,
                         Integer bpDiastolic, int bpDays, Double weightKg, Double bodyFatPct, String bedtime,
                         Integer bedtimeSdMin, String wakeTime, Integer deepSleepMinutes, Integer remSleepMinutes,
                         Double spo2Avg, Double spo2Min, Double distanceKm, Integer sleepScore,
                         Integer energyScore, Integer activeMinutes, Integer activeCalories, Integer floors) {
    }

    public record WearableSummary(int historyDays, String lastDate, Period week, Period previousWeek,
                                  Period last28) {
        public boolean hasData() {
            return historyDays > 0;
        }

        /** 28-day home/watch blood pressure, or null when fewer than {@link #MIN_BP_DAYS} days were measured. */
        public RiskAssessmentCalculator.HomeBloodPressure homeBloodPressure() {
            if (last28 == null || last28.bpDays() < MIN_BP_DAYS || last28.bpSystolic() == null) {
                return null;
            }
            return new RiskAssessmentCalculator.HomeBloodPressure(last28.bpSystolic(), last28.bpDiastolic(),
                                                                  last28.bpDays());
        }
    }

    private WearableAnalyzer() {
    }

    public static WearableSummary summarize(ReportData data) {
        List<WearableDaily> rows = data.wearable();
        LocalDate last = data.localDate(data.endMillis() - 1);
        String lastDate = rows.isEmpty() ? null : rows.get(rows.size() - 1)
                                                      .getDate()
                                                      .toString();
        return new WearableSummary(rows.size(), lastDate, period(rows, last.minusDays(6), last),
                                   period(rows, last.minusDays(13), last.minusDays(7)),
                                   period(rows, last.minusDays(27), last));
    }

    /** Averages over the rows dated {@code from}..{@code to} (inclusive). */
    public static Period period(List<WearableDaily> all, LocalDate from, LocalDate to) {
        List<WearableDaily> rows = all.stream()
                                      .filter(r -> r.getDate() != null && !r.getDate()
                                                                            .isBefore(from) && !r.getDate()
                                                                                                 .isAfter(to))
                                      .toList();
        List<WearableDaily> bp = rows.stream()
                                     .filter(r -> r.getBpSystolic() != null)
                                     .toList();
        Double sleep = mean(rows, r -> r.getSleepMinutes() == null ? null : r.getSleepMinutes()
                                                                               .doubleValue());
        List<Double> bedtimes = rows.stream()
                                    .map(WearableAnalyzer::bedtimeMinutes)
                                    .filter(Objects::nonNull)
                                    .map(Integer::doubleValue)
                                    .toList();
        Double bedtime = bedtimes.isEmpty() ? null : Stats.mean(bedtimes);
        Double wake = mean(rows, r -> r.getSleepEnd() == null ? null : (double) fromNoon(r.getSleepEnd()));
        Double spo2 = mean(rows, WearableDaily::getSpo2Avg);
        Double distance = mean(rows, WearableDaily::getDistanceKm);
        Double spo2Min = rows.stream()
                             .map(WearableDaily::getSpo2Min)
                             .filter(Objects::nonNull)
                             .min(Double::compare)
                             .orElse(null);
        return new Period(from.toString(), to.toString(), rows.size(), round(mean(rows, i(WearableDaily::getSteps))),
                          exerciseMinutes(rows),
                          sleep == null ? null : Stats.r1(sleep / 60), round(mean(rows,
                                                                                  i(WearableDaily::getRestingHeartRate))),
                          round(mean(rows, i(WearableDaily::getAvgHeartRate))),
                          round(mean(bp, i(WearableDaily::getBpSystolic))),
                          round(mean(bp, i(WearableDaily::getBpDiastolic))), bp.size(),
                          lastValue(rows, WearableDaily::getWeightKg), lastValue(rows, WearableDaily::getBodyFatPct),
                          clock(bedtime), bedtimes.size() < 3 ? null : round(Stats.sd(Stats.toArray(bedtimes))), clock(wake),
                          round(mean(rows, i(WearableDaily::getDeepSleepMinutes))),
                          round(mean(rows, i(WearableDaily::getRemSleepMinutes))),
                          spo2 == null ? null : Stats.r1(spo2), spo2Min, distance == null ? null : Stats.r1(distance),
                          round(mean(rows, i(WearableDaily::getSleepScore))),
                          round(mean(rows, i(WearableDaily::getEnergyScore))),
                          round(mean(rows, i(WearableDaily::getActiveMinutes))),
                          round(mean(rows, i(WearableDaily::getActiveCalories))),
                          round(mean(rows, i(WearableDaily::getFloors))));
    }

    /**
     * Mean exercise-session minutes per day over the days the watch was worn (steps present). The phone sends no value
     * for a day without a session, so such a day counts as 0 (as {@code ActivityAnalyzer} does); a report must not read
     * the missing value as missing data. Null only without any worn day.
     */
    static Integer exerciseMinutes(List<WearableDaily> rows) {
        List<WearableDaily> worn = rows.stream()
                                       .filter(r -> r.getSteps() != null)
                                       .toList();
        return round(mean(worn, r -> r.getExerciseMinutes() == null ? 0.0 : r.getExerciseMinutes()
                                                                                .doubleValue()));
    }

    /** Start of the night's main sleep as minutes from noon (23:40 → 700, 00:30 → 750); null without it. */
    public static Integer bedtimeMinutes(WearableDaily r) {
        return r.getSleepStart() == null ? null : fromNoon(r.getSleepStart());
    }

    public static int fromNoon(LocalTime t) {
        return (t.toSecondOfDay() / 60 + 720) % 1440;
    }

    /** Minutes from noon → "HH:mm". */
    public static String clock(Double minutesFromNoon) {
        if (minutesFromNoon == null) {
            return null;
        }
        int m = ((int) Math.round(minutesFromNoon) + 720) % 1440;
        return "%02d:%02d".formatted(m / 60, m % 60);
    }


    private static Function<WearableDaily, Double> i(Function<WearableDaily, Integer> getter) {
        return r -> getter.apply(r) == null ? null : getter.apply(r)
                                                         .doubleValue();
    }

    private static Double mean(List<WearableDaily> rows, Function<WearableDaily, Double> getter) {
        List<Double> values = rows.stream()
                                  .map(getter)
                                  .filter(Objects::nonNull)
                                  .toList();
        return values.isEmpty() ? null : Stats.mean(values);
    }

    private static Integer round(Double v) {
        return v == null ? null : (int) Math.round(v);
    }

    private static Double lastValue(List<WearableDaily> rows, Function<WearableDaily, Double> getter) {
        Double last = null;
        for (WearableDaily r : rows) {
            if (getter.apply(r) != null) {
                last = getter.apply(r);
            }
        }
        return last == null ? null : Stats.r1(last);
    }

    /** Values of one field over the given rows, for percentiles. */
    static List<Double> values(List<WearableDaily> rows, Function<WearableDaily, Integer> getter) {
        List<Double> values = new ArrayList<>();
        for (WearableDaily r : rows) {
            Integer v = getter.apply(r);
            if (v != null) {
                values.add(v.doubleValue());
            }
        }
        return values;
    }
}
