package pl.diabetes.calculator.report.health;

import pl.diabetes.calculator.model.entity.WearableDaily;
import pl.diabetes.calculator.report.metrics.Stats;

import java.util.List;
import java.util.Objects;

/**
 * Activity: steps, exercise minutes per week against the WHO target (150-300 min of moderate activity a week),
 * active days and distance. Only days the watch was worn (steps present) count; on such a day no exercise session
 * means 0 minutes.
 * <p>
 * Status: no worn days → no data; otherwise the better of two measures: steps per day (at least 8000 → good,
 * 5000-7999 → attention, less → concern) and exercise sessions (at least 150 min/week → good, 75-149 → attention,
 * less → concern). Sessions only raise the status: they exist only when the watch detects or is told a workout, so
 * their absence says nothing about movement (Samsung "active time" is not used: it counts all movement, mean 68 min
 * a day, so the WHO threshold would always be met).
 */
public final class ActivityAnalyzer {

    static final int WHO_MIN_PER_WEEK = 150;
    static final int ACTIVE_DAY_STEPS = 8000;

    /**
     * @param activeDays           days with 30+ min of exercise or {@link #ACTIVE_DAY_STEPS}+ steps
     * @param activeMinutes        Samsung Health active time per day (all movement, not only exercise sessions)
     * @param activeCalories       calories burned in activity per day, caloriesTotal = all calories per day (kcal)
     * @param floors               floors climbed per day
     */
    public record Activity(int days, Integer steps, Integer previousSteps, Integer exerciseMinPerWeek,
                           Integer previousExerciseMinPerWeek, int activeDays, Double distanceKm, AreaStatus status,
                           Integer activeMinutes, Integer previousActiveMinutes, Integer activeCalories,
                           Integer caloriesTotal, Integer floors) {
    }

    private ActivityAnalyzer() {
    }

    public static Activity analyze(HealthData data) {
        List<WearableDaily> rows = worn(data.wearableIn(data.period()));
        List<WearableDaily> previous = worn(data.wearableIn(data.period()
                                                                .previous()));
        Integer steps = SleepAnalyzer.round(SleepAnalyzer.mean(rows.stream()
                                                                   .map(r -> r.getSteps()
                                                                              .doubleValue())
                                                                   .toList()));
        Integer exercise = perWeek(rows);
        int active = (int) rows.stream()
                               .filter(r -> (r.getExerciseMinutes() != null && r.getExerciseMinutes() >= 30)
                                       || r.getSteps() >= ACTIVE_DAY_STEPS)
                               .count();
        Double distance = SleepAnalyzer.mean(rows.stream()
                                                 .map(WearableDaily::getDistanceKm)
                                                 .filter(Objects::nonNull)
                                                 .toList());
        return new Activity(rows.size(), steps, SleepAnalyzer.round(SleepAnalyzer.mean(previous.stream()
                                                                                               .map(r -> r.getSteps()
                                                                                                          .doubleValue())
                                                                                               .toList())),
                            exercise, perWeek(previous), active, distance == null ? null : Stats.r1(distance),
                            status(rows.size(), exercise, steps),
                            mean(rows, WearableDaily::getActiveMinutes), mean(previous, WearableDaily::getActiveMinutes),
                            mean(rows, WearableDaily::getActiveCalories), mean(rows, WearableDaily::getCaloriesTotal),
                            mean(rows, WearableDaily::getFloors));
    }

    private static Integer mean(List<WearableDaily> rows, java.util.function.Function<WearableDaily, Integer> getter) {
        return SleepAnalyzer.round(SleepAnalyzer.mean(rows.stream()
                                                          .map(getter)
                                                          .filter(Objects::nonNull)
                                                          .map(Integer::doubleValue)
                                                          .toList()));
    }

    static AreaStatus status(int days, Integer exercisePerWeek, Integer steps) {
        if (days == 0) {
            return AreaStatus.NO_DATA;
        }
        int exercise = exercisePerWeek == null ? 0 : exercisePerWeek;
        int dailySteps = steps == null ? 0 : steps;
        if (dailySteps >= ACTIVE_DAY_STEPS || exercise >= WHO_MIN_PER_WEEK) {
            return AreaStatus.GOOD;
        }
        return dailySteps >= 5000 || exercise >= WHO_MIN_PER_WEEK / 2 ? AreaStatus.ATTENTION : AreaStatus.CONCERN;
    }

    private static List<WearableDaily> worn(List<WearableDaily> rows) {
        return rows.stream()
                   .filter(r -> r.getSteps() != null && r.getSteps() > 0)
                   .toList();
    }

    private static Integer perWeek(List<WearableDaily> rows) {
        if (rows.isEmpty()) {
            return null;
        }
        int sum = rows.stream()
                      .mapToInt(r -> r.getExerciseMinutes() == null ? 0 : r.getExerciseMinutes())
                      .sum();
        return (int) Math.round(sum * 7.0 / rows.size());
    }
}
