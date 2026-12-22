package pl.diabetes.calculator.report.health;

import pl.diabetes.calculator.model.entity.WearableDaily;
import pl.diabetes.calculator.report.data.LoopState;
import pl.diabetes.calculator.report.metrics.Stats;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Recovery: resting heart rate of the period against the personal baseline (median of the watch history, from
 * {@link #MIN_BASELINE_DAYS} days), and early-warning days: resting heart rate at least baseline + 5 together with an
 * AAPS autosens day median of at least 1.1 (the body needs more insulin) – the pattern of a coming infection or
 * overload. HRV and skin temperature would sharpen this, but Samsung Health does not write them to Health Connect.
 * <p>
 * Status: no resting heart rate → no data; 2+ warning days or period mean at least baseline + 5 → attention; else
 * good.
 */
public final class RecoveryAnalyzer {

    static final int MIN_BASELINE_DAYS = 8;
    static final int ELEVATED_BPM = 5;
    static final double RESISTANT_RATIO = 1.1;

    /**
     * @param warningDays         dates with the early-warning pattern, with the values
     * @param energyScore         mean Samsung Health energy score (0-100) of the period; baseline = median of the history
     */
    public record Recovery(int restingDays, Integer restingHeartRate, Integer previousRestingHeartRate,
                           Integer baselineRestingHeartRate, Double autosensMedian, List<String> warningDays,
                           AreaStatus status, Integer energyScore, Integer previousEnergyScore,
                           Integer baselineEnergyScore, int energyDays) {
    }

    private RecoveryAnalyzer() {
    }

    public static Recovery analyze(HealthData data) {
        HealthPeriod p = data.period();
        List<WearableDaily> rows = data.wearableIn(p)
                                       .stream()
                                       .filter(r -> r.getRestingHeartRate() != null)
                                       .toList();
        List<Double> history = data.wearable()
                                   .stream()
                                   .map(WearableDaily::getRestingHeartRate)
                                   .filter(Objects::nonNull)
                                   .map(Integer::doubleValue)
                                   .toList();
        Double baseline = history.size() < MIN_BASELINE_DAYS ? null : Stats.median(history);
        Map<LocalDate, Double> autosens = autosensByDay(data);
        List<String> warnings = new ArrayList<>();
        if (baseline != null) {
            for (WearableDaily r : rows) {
                Double ratio = autosens.get(r.getDate());
                if (r.getRestingHeartRate() >= baseline + ELEVATED_BPM && ratio != null && ratio >= RESISTANT_RATIO) {
                    warnings.add("%s: tętno spoczynkowe %d (norma %.0f), autosens %.2f".formatted(
                            r.getDate(), r.getRestingHeartRate(), baseline, ratio));
                }
            }
        }
        Integer mean = SleepAnalyzer.round(SleepAnalyzer.mean(rows.stream()
                                                                  .map(r -> r.getRestingHeartRate()
                                                                             .doubleValue())
                                                                  .toList()));
        Integer previous = SleepAnalyzer.round(SleepAnalyzer.mean(data.wearableIn(p.previous())
                                                                      .stream()
                                                                      .map(WearableDaily::getRestingHeartRate)
                                                                      .filter(Objects::nonNull)
                                                                      .map(Integer::doubleValue)
                                                                      .toList()));
        List<Double> ratios = autosens.entrySet()
                                      .stream()
                                      .filter(e -> p.contains(e.getKey()))
                                      .map(Map.Entry::getValue)
                                      .toList();
        AreaStatus status = mean == null ? AreaStatus.NO_DATA
                : warnings.size() >= 2 || (baseline != null && mean >= baseline + ELEVATED_BPM) ? AreaStatus.ATTENTION
                : AreaStatus.GOOD;
        List<Double> energy = values(data.wearableIn(p), WearableDaily::getEnergyScore);
        List<Double> energyHistory = values(data.wearable(), WearableDaily::getEnergyScore);
        return new Recovery(rows.size(), mean, previous, baseline == null ? null : (int) Math.round(baseline),
                            ratios.isEmpty() ? null : Stats.r2(Stats.median(ratios)), warnings, status,
                            SleepAnalyzer.round(SleepAnalyzer.mean(energy)),
                            SleepAnalyzer.round(SleepAnalyzer.mean(values(data.wearableIn(p.previous()),
                                                                          WearableDaily::getEnergyScore))),
                            energyHistory.size() < MIN_BASELINE_DAYS ? null
                                    : (int) Math.round(Stats.median(energyHistory)), energy.size());
    }

    private static List<Double> values(List<WearableDaily> rows,
                                       java.util.function.Function<WearableDaily, Integer> getter) {
        return rows.stream()
                   .map(getter)
                   .filter(Objects::nonNull)
                   .map(Integer::doubleValue)
                   .toList();
    }

    /** Median autosens ratio per local day of the loop runs. */
    static Map<LocalDate, Double> autosensByDay(HealthData data) {
        Map<LocalDate, List<Double>> byDay = new TreeMap<>();
        for (LoopState s : data.report()
                               .loopStates()) {
            if (s.sensitivityRatio() != null) {
                byDay.computeIfAbsent(data.report()
                                          .localDate(s.time()), d -> new ArrayList<>())
                     .add(s.sensitivityRatio());
            }
        }
        Map<LocalDate, Double> result = new TreeMap<>();
        byDay.forEach((d, v) -> result.put(d, Stats.median(v)));
        return result;
    }
}
