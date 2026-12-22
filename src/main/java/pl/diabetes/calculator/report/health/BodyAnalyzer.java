package pl.diabetes.calculator.report.health;

import pl.diabetes.calculator.model.entity.HealthRecord;
import pl.diabetes.calculator.model.entity.HealthRecordType;
import pl.diabetes.calculator.model.entity.WearableDaily;
import pl.diabetes.calculator.report.data.FoodPortion;
import pl.diabetes.calculator.report.data.MealEpisode;
import pl.diabetes.calculator.report.metrics.Stats;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Body and energy: weight (watch scale and lab form, per date; the lab form wins on the same date), its change in the
 * period, BMI (when {@code report.patient.height-cm} is set), body fat, the latest waist, and energy and protein eaten,
 * from the calculator meals with full composition (an estimate: not every meal is logged).
 * <p>
 * Status (men): body fat at least 25%, waist at least 102 cm or BMI at least 30 → concern; body fat at least 20%,
 * waist at least 94 cm, BMI at least 25 or a gain over 1 kg in the period → attention; any data → good; else no data.
 */
public final class BodyAnalyzer {

    /**
     * @param weightChangeKg  last minus first weight of the period (2 weighings needed)
     * @param waistDate       date of the latest waist entry (any time up to the period end)
     * @param mealDays        days with at least one meal with full composition
     * @param kcalPerDay      energy of those meals per such day
     * @param proteinPerKg    protein of those meals per day and kg of body weight
     */
    public record Body(int weighings, Double weightKg, Double weightChangeKg, Double previousWeightKg, Double bmi,
                       Double bodyFatPct, Double waistCm, String waistDate, int mealDays, Integer kcalPerDay,
                       Double proteinGPerDay, Double proteinPerKg, AreaStatus status) {
    }

    private BodyAnalyzer() {
    }

    public static Body analyze(HealthData data) {
        HealthPeriod p = data.period();
        TreeMap<LocalDate, Double> weights = weights(data);
        List<Double> inPeriod = weights.entrySet()
                                       .stream()
                                       .filter(e -> p.contains(e.getKey()))
                                       .map(Map.Entry::getValue)
                                       .toList();
        Double last = inPeriod.isEmpty() ? null : inPeriod.get(inPeriod.size() - 1);
        Double change = inPeriod.size() < 2 ? null : Stats.r1(last - inPeriod.get(0));
        Double previous = weights.entrySet()
                                 .stream()
                                 .filter(e -> p.previous()
                                               .contains(e.getKey()))
                                 .map(Map.Entry::getValue)
                                 .reduce((a, b) -> b)
                                 .orElse(null);
        Integer height = data.patient()
                             .getHeightCm();
        Double bmi = last == null || height == null || height < 100 ? null
                : Stats.r1(last / Math.pow(height / 100.0, 2));
        Double fat = data.wearableIn(p)
                         .stream()
                         .map(WearableDaily::getBodyFatPct)
                         .filter(java.util.Objects::nonNull)
                         .reduce((a, b) -> b)
                         .orElse(null);
        HealthRecord waist = data.records()
                                 .stream()
                                 .filter(r -> r.getType() == HealthRecordType.WAIST && r.getValue() != null
                                         && r.getDate() != null && !r.getDate()
                                                                     .isAfter(p.to()))
                                 .max(Comparator.comparing(HealthRecord::getDate))
                                 .orElse(null);
        Map<LocalDate, double[]> food = foodByDay(data);
        Integer kcal = food.isEmpty() ? null : (int) Math.round(food.values()
                                                                    .stream()
                                                                    .mapToDouble(v -> v[0])
                                                                    .average()
                                                                    .orElse(0));
        Double protein = food.isEmpty() ? null : Stats.r1(food.values()
                                                              .stream()
                                                              .mapToDouble(v -> v[1])
                                                              .average()
                                                              .orElse(0));
        Double perKg = protein == null || last == null ? null : Stats.r2(protein / last);
        Double waistCm = waist == null ? null : waist.getValue();
        return new Body(inPeriod.size(), last, change, previous, bmi, fat, waistCm,
                        waist == null ? null : waist.getDate()
                                                    .toString(), food.size(), kcal, protein, perKg,
                        status(last, bmi, fat, waistCm, change));
    }

    static AreaStatus status(Double weight, Double bmi, Double fat, Double waist, Double change) {
        if (weight == null && fat == null && waist == null) {
            return AreaStatus.NO_DATA;
        }
        if ((fat != null && fat >= 25) || (waist != null && waist >= 102) || (bmi != null && bmi >= 30)) {
            return AreaStatus.CONCERN;
        }
        if ((fat != null && fat >= 20) || (waist != null && waist >= 94) || (bmi != null && bmi >= 25)
                || (change != null && change > 1)) {
            return AreaStatus.ATTENTION;
        }
        return AreaStatus.GOOD;
    }

    /** Weight per date: watch scale, overwritten by the lab form on the same date. */
    static TreeMap<LocalDate, Double> weights(HealthData data) {
        TreeMap<LocalDate, Double> weights = new TreeMap<>();
        data.wearable()
            .stream()
            .filter(w -> w.getWeightKg() != null)
            .forEach(w -> weights.put(w.getDate(), w.getWeightKg()));
        data.records()
            .stream()
            .filter(r -> r.getType() == HealthRecordType.WEIGHT && r.getValue() != null && r.getDate() != null)
            .forEach(r -> weights.put(r.getDate(), r.getValue()));
        return weights;
    }

    /** Energy (kcal) and protein (g) per day of the period, from meals with full composition only. */
    static Map<LocalDate, double[]> foodByDay(HealthData data) {
        Map<LocalDate, double[]> byDay = new HashMap<>();
        for (MealEpisode m : data.report()
                                 .meals()) {
            LocalDate day = data.report()
                                .localDate(m.start());
            if (!data.period()
                     .contains(day) || !m.hasComposition()) {
                continue;
            }
            double[] sum = byDay.computeIfAbsent(day, d -> new double[2]);
            for (FoodPortion f : m.foods()) {
                sum[0] += f.energy() == null ? 0 : f.energy();
                sum[1] += f.protein() == null ? 0 : f.protein();
            }
        }
        return byDay;
    }
}
