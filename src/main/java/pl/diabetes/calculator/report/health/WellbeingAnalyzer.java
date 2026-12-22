package pl.diabetes.calculator.report.health;

import pl.diabetes.calculator.model.entity.WellbeingCheckin;
import pl.diabetes.calculator.report.metrics.Stats;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * The monthly "Samopoczucie" area from the weekly check-ins whose week overlaps the period. WHO-5 cut-offs: &lt; 50
 * poor wellbeing, ≤ 28 likely depression (a reason to talk to a doctor, not a diagnosis). Status: none → no data;
 * a week ≤ 28 or mean &lt; 50 → concern; mean &lt; 60, stress mean ≥ 7 or a distress source in at least half of the
 * weeks → attention; else good. Under {@link #MIN_WEEKS} weeks at most attention ("orientacyjnie").
 */
public final class WellbeingAnalyzer {

    static final int MIN_WEEKS = 2;

    private WellbeingAnalyzer() {
    }

    public record Wellbeing(AreaStatus status, int weeks, Integer who5Mean, Integer who5Min, Double stressMean,
                            Double energyMean, Double sleepQualityMean, Double burdenMean,
                            List<String> frequentSources, boolean indicative) {
    }

    public static List<WellbeingCheckin> inPeriod(HealthData data) {
        List<WellbeingCheckin> all = data.report()
                                         .wellbeing();
        return all == null ? List.of() : all.stream()
                                            .filter(c -> !c.weekEnd()
                                                           .isBefore(data.period()
                                                                         .from()) && !c.getWeekStart()
                                                                                       .isAfter(data.period()
                                                                                                    .to()))
                                            .toList();
    }

    public static Wellbeing analyze(HealthData data) {
        List<WellbeingCheckin> weeks = inPeriod(data);
        if (weeks.isEmpty()) {
            return new Wellbeing(AreaStatus.NO_DATA, 0, null, null, null, null, null, null, List.of(), false);
        }
        int n = weeks.size();
        int who5Mean = (int) Math.round(weeks.stream()
                                             .mapToInt(WellbeingCheckin::who5Score)
                                             .average()
                                             .orElse(0));
        int who5Min = weeks.stream()
                           .mapToInt(WellbeingCheckin::who5Score)
                           .min()
                           .orElse(0);
        Double stress = mean(weeks, WellbeingCheckin::getStress);
        Map<String, Integer> sourceCounts = new LinkedHashMap<>();
        weeks.forEach(c -> {
            if (c.getDistressSources() != null) {
                c.getDistressSources()
                 .forEach(s -> sourceCounts.merge(s, 1, Integer::sum));
            }
        });
        List<String> frequent = WellbeingCodes.labels(sourceCounts.entrySet()
                                                                  .stream()
                                                                  .filter(e -> e.getValue() * 2 >= n)
                                                                  .map(Map.Entry::getKey)
                                                                  .toList(), WellbeingCodes.DISTRESS);
        AreaStatus status;
        if (who5Min <= 28 || who5Mean < 50) {
            status = AreaStatus.CONCERN;
        } else if (who5Mean < 60 || stress != null && stress >= 7 || !frequent.isEmpty()) {
            status = AreaStatus.ATTENTION;
        } else {
            status = AreaStatus.GOOD;
        }
        boolean indicative = n < MIN_WEEKS;
        if (indicative && status == AreaStatus.CONCERN) {
            status = AreaStatus.ATTENTION;
        }
        return new Wellbeing(status, n, who5Mean, who5Min, stress, mean(weeks, WellbeingCheckin::getEnergy),
                             mean(weeks, WellbeingCheckin::getSleepQuality),
                             mean(weeks, WellbeingCheckin::getDiabetesBurden), frequent, indicative);
    }

    private static Double mean(List<WellbeingCheckin> weeks, Function<WellbeingCheckin, Integer> field) {
        var values = weeks.stream()
                          .map(field)
                          .filter(Objects::nonNull)
                          .mapToInt(Integer::intValue)
                          .average();
        return values.isPresent() ? Stats.r1(values.getAsDouble()) : null;
    }
}
