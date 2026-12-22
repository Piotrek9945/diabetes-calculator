package pl.diabetes.calculator.report.metrics;

import pl.diabetes.calculator.bolus.MealBolusProperties;
import pl.diabetes.calculator.model.entity.MealBolus;
import pl.diabetes.calculator.report.data.ReportData;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * How the calculator's meal doses ({@code meal_bolus}, {@code bolus.BolusCalculator}, docs §8.2) worked over the last
 * 28 days, so the weekly report can tune {@code meal-bolus.*} (docs §8.12). Each logged dose is matched to the meal it
 * started (the meal starting from 30 min before to 10 min after it); a meal with several submissions takes the last one (it is the dose of all of them; before 13.12.2026 they are summed).
 * <p>
 * Per meal window, from {@link #MIN_MEALS} meals: hypo in 5 h ≥ {@link #HYPO_HIGH_PCT}% or median effective/logged
 * carbs below {@link #RATIO_LOW} → fraction −{@link #STEP}; hypo ≤ {@link #HYPO_LOW_PCT}%, median peak rise ≥
 * {@link #PEAK_HIGH} mg/dl and ratio not below 1 → +{@link #STEP}; limits {@link #FRACTION_MIN}-{@link #FRACTION_MAX}.
 * IOB weight: not tuned since the dose is a balance (AD-20, 15.12.2026); it stays 1.0.
 * <p>
 * Activity ({@code meal-bolus.steps-low|high}, {@code activity-factor-low|high}): meals whose dose was lowered for steps
 * vs meals with steps known and no reduction, from {@link #MIN_ACTIVITY_MEALS} and {@link #MIN_MEALS}: activity meals
 * with ≥ 15 points more hypos → both factors −{@link #STEP} (stronger reduction, down to 0.5); no more hypos and a
 * 20+ mg/dl higher median peak → both +{@link #STEP} (up to 1.0). Meals with 1000 steps up to {@code steps-low}
 * (no reduction) with ≥ 15 points more hypos than meals under 1000 steps → {@code steps-low} −500 (down to 1000). The
 * code proposes; the user decides.
 */
public final class BolusCalibrationAnalyzer {

    static final long DAYS = 28;
    /** First submissions logged as the cumulative dose of the unbolused meals (before: one per submission). */
    static final java.time.Instant CUMULATIVE_SINCE = java.time.LocalDate.of(2026, 12, 13)
                                                                       .atStartOfDay(java.time.ZoneId.of("Europe/Warsaw"))
                                                                       .toInstant();
    static final int MIN_MEALS = 8;
    static final double HYPO_HIGH_PCT = 15;
    static final double HYPO_LOW_PCT = 5;
    static final double RATIO_LOW = 0.8;
    static final double PEAK_HIGH = 60;
    static final double STEP = 0.05;
    static final double FRACTION_MIN = 0.6;
    static final double FRACTION_MAX = 1.0;
    static final double IOB_SPLIT = 1.0;
    static final long MATCH_BEFORE = 30 * 60_000L;
    static final long MATCH_AFTER = 10 * 60_000L;
    static final int MIN_ACTIVITY_MEALS = 5;
    static final int FEW_STEPS = 1000;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private BolusCalibrationAnalyzer() {
    }

    /**
     * One meal with the calculator's dose and what followed.
     *
     * @param dose        the dose the reply gave for the meal (its last submission; before 13.12.2026 the sum of its submissions), U
     * @param calculation the reply's "Sposób obliczenia" terms (first submission)
     * @param bolusGiven  manual boluses from 30 min before to 5 h after the meal start (did the user follow it), U
     * @param carbRatio   effective / logged carbs of the meal's block
     */
    public record MealDose(String time, String window, double carbs, double dose, String calculation, Integer bg,
                           Double freeIob, Double bolusGiven, Integer peakRise, Integer minBg, boolean hypo,
                           Double carbRatio, Integer steps, Double activityFactor) {
    }

    /** One group of meals by the steps of the hour before them. */
    public record StepsGroup(String group, int meals, Double hypoPct, Double medianPeakRise) {
    }

    /**
     * @param signal      "za mało danych", "bez zmian", "mocniej zmniejszać", "słabiej zmniejszać"
     * @param suggestions application.yml keys to change, empty for none
     */
    public record ActivityStats(List<StepsGroup> groups, String signal, String reason, List<String> suggestions) {
    }

    /** @param signal "za mało danych", "bez zmian", "zmniejszyć", "zwiększyć" */
    public record WindowStats(String window, String key, double fraction, int meals, Double hypoPct,
                              Double medianPeakRise, Double medianCarbRatio, String signal, Double suggested) {
    }

    /**
     * @param rules       the formula with the current application.yml values
     * @param doses       logged doses in the 28 days
     * @param meals       meals they were matched to
     * @param suggestions application.yml keys to change ("meal-bolus.fraction-lunch: 0.9 → 0.85"), empty for none
     * @param recentMeals the last 20 meals, newest first
     */
    public record BolusCalibration(String rules, int doses, int meals, List<WindowStats> windows, String iobSignal,
                                   Double iobSuggested, String iobReason, ActivityStats activity,
                                   List<String> suggestions, List<MealDose> recentMeals) {
    }

    public static BolusCalibration analyze(ReportData data, List<MealOutcome> outcomes, MealBolusProperties rules) {
        long to = data.endMillis();
        long from = to - DAYS * ReportData.DAY;
        Map<MealOutcome, List<MealBolus>> byMeal = new LinkedHashMap<>();
        int doses = 0;
        for (MealBolus b : data.mealBoluses()) {
            if (b.getCreatedAt() == null || b.getCreatedAt()
                                             .toEpochMilli() < from || b.getCreatedAt()
                                                                        .toEpochMilli() >= to) {
                continue;
            }
            doses++;
            long t = b.getCreatedAt()
                      .toEpochMilli();
            outcomes.stream()
                    .filter(m -> m.startMillis() >= t - MATCH_BEFORE && m.startMillis() <= t + MATCH_AFTER)
                    .max(java.util.Comparator.comparingLong(MealOutcome::startMillis))
                    .ifPresent(m -> byMeal.computeIfAbsent(m, k -> new ArrayList<>())
                                          .add(b));
        }
        List<MealDose> meals = new ArrayList<>();
        byMeal.forEach((m, rows) -> meals.add(mealDose(m, rows, data.zone())));
        List<String> suggestions = new ArrayList<>();
        List<WindowStats> windows = new ArrayList<>();
        String[][] defs = {{"śniadanie", "meal-bolus.fraction-breakfast"}, {"obiad", "meal-bolus.fraction-lunch"},
                {"kolacja", "meal-bolus.fraction-dinner"}, {"późno", "meal-bolus.fraction-late"}};
        for (String[] d : defs) {
            List<MealDose> in = meals.stream()
                                     .filter(m -> m.window()
                                                   .equals(d[0]))
                                     .toList();
            WindowStats w = window(d[0], d[1], rules.fractionFor(d[0]), in);
            windows.add(w);
            if (w.suggested() != null) {
                suggestions.add("%s: %s → %s".formatted(w.key(), format(w.fraction()), format(w.suggested())));
            }
        }
        // From 15.12.2026 the dose is a balance (AD-20): all insulin on board is taken off and the carb need is on the
        // same curve, so the IOB weight stays 1.0 and is no longer tuned.
        String iobSignal = "nie dotyczy";
        Double iobSuggested = null;
        String iobReason = "od 15.12.2026 dawka to bilans (AD-20): całe IOB odejmowane, waga IOB stała 1.0";
        ActivityStats activity = activity(meals, rules);
        suggestions.addAll(activity.suggestions());
        List<MealDose> recent = new ArrayList<>(meals);
        java.util.Collections.reverse(recent);
        return new BolusCalibration(describe(rules), doses, meals.size(), windows, iobSignal, iobSuggested, iobReason,
                                    activity, suggestions, recent.subList(0, Math.min(20, recent.size())));
    }

    private static MealDose mealDose(MealOutcome m, List<MealBolus> rows, ZoneId zone) {
        MealBolus first = rows.get(0);
        double dose = rows.stream()
                          .map(r -> rowDose(r, rows))
                          .filter(Objects::nonNull)
                          .mapToDouble(Double::doubleValue)
                          .sum();
        double carbs = rows.stream()
                           .map(r -> rowCarbs(r, rows))
                           .filter(Objects::nonNull)
                           .mapToDouble(Double::doubleValue)
                           .sum();
        Double free = first.getIob() == null ? null : Math.max(0, first.getIob() - (first.getCob() == null
                || first.getCarbRatio() == null || first.getCarbRatio() <= 0 ? 0 : first.getCob() / first.getCarbRatio()));
        double activityFactor = first.getActivityFactor() == null ? 1 : first.getActivityFactor();
        String calculation = "%s × %d%%%s + korekta %s + trend %s − IOB %s%s".formatted(
                format(nz(first.getFullMealDose())), Math.round(nz(first.getFraction()) * 100),
                activityFactor < 1 ? " × ruch %d%%".formatted(Math.round(activityFactor * 100)) : "",
                format(nz(first.getCorrection())), format(nz(first.getTrend())), format(nz(first.getIobPart())),
                first.getSafetyNote() == null ? "" : "; " + first.getSafetyNote());
        return new MealDose(TIME.format(first.getCreatedAt()
                                             .atZone(zone)), m.window(), round(carbs), round(dose), calculation,
                            first.getBg(), free == null ? null : round(free), m.insulinBolus(), m.peakRise(),
                            m.minBg(), m.hypo(), m.carbRatio(), first.getSteps(), first.getActivityFactor());
    }

    /**
     * From {@link #CUMULATIVE_SINCE} a logged row is the dose of ALL meals since the last bolus (the correction counts
     * once), so a later row of the same meal replaces the earlier ones; older rows are one submission each and add up.
     */
    private static boolean superseded(MealBolus row, List<MealBolus> rows) {
        return row.getCreatedAt() != null && !row.getCreatedAt()
                                                  .isBefore(CUMULATIVE_SINCE) && rows.stream()
                .anyMatch(o -> o != row && o.getCreatedAt() != null && o.getCreatedAt()
                                                                        .isAfter(row.getCreatedAt())
                        && !o.getCreatedAt()
                             .isBefore(CUMULATIVE_SINCE));
    }

    private static Double rowDose(MealBolus row, List<MealBolus> rows) {
        return superseded(row, rows) ? null : row.getProposedDose();
    }

    private static Double rowCarbs(MealBolus row, List<MealBolus> rows) {
        return superseded(row, rows) ? null : row.getCarbs();
    }

    static ActivityStats activity(List<MealDose> meals, MealBolusProperties r) {
        List<MealDose> known = filter(meals, m -> m.steps() != null);
        List<MealDose> reduced = filter(known, m -> m.activityFactor() != null && m.activityFactor() < 1);
        List<MealDose> notReduced = filter(known, m -> m.activityFactor() == null || m.activityFactor() >= 1);
        List<MealDose> few = filter(notReduced, m -> m.steps() < FEW_STEPS);
        List<MealDose> some = filter(notReduced, m -> m.steps() >= FEW_STEPS);
        List<StepsGroup> groups = List.of(group("ruch (dawka zmniejszona)", reduced),
                                          group("kroki %d-%d (bez zmniejszenia)".formatted(FEW_STEPS, r.getStepsLow()), some),
                                          group("kroki < %d".formatted(FEW_STEPS), few));
        List<String> suggestions = new ArrayList<>();
        String signal = "za mało danych";
        String reason = "%d posiłków ze zmniejszoną dawką (potrzeba %d), %d bez (potrzeba %d)".formatted(
                reduced.size(), MIN_ACTIVITY_MEALS, notReduced.size(), MIN_MEALS);
        if (reduced.size() >= MIN_ACTIVITY_MEALS && notReduced.size() >= MIN_MEALS) {
            StepsGroup a = groups.get(0);
            StepsGroup b = group("", notReduced);
            reason = "hipo %s%% vs %s%%, wzrost (mediana) %s vs %s mg/dl".formatted(a.hypoPct(), b.hypoPct(),
                                                                                  a.medianPeakRise(), b.medianPeakRise());
            signal = "bez zmian";
            double step = 0;
            if (a.hypoPct() - b.hypoPct() >= 15) {
                step = -STEP;
                signal = "mocniej zmniejszać";
            } else if (a.hypoPct() <= b.hypoPct() && a.medianPeakRise() != null && b.medianPeakRise() != null
                    && a.medianPeakRise() - b.medianPeakRise() >= 20) {
                step = STEP;
                signal = "słabiej zmniejszać";
            }
            if (step != 0) {
                factor(suggestions, "meal-bolus.activity-factor-low", r.getActivityFactorLow(), step);
                factor(suggestions, "meal-bolus.activity-factor-high", r.getActivityFactorHigh(), step);
                if (suggestions.isEmpty()) {
                    signal = "bez zmian (granica 0.5-1.0)";
                }
            }
        }
        if (some.size() >= MIN_ACTIVITY_MEALS && few.size() >= MIN_MEALS
                && hypoPct(some) - hypoPct(few) >= 15 && r.getStepsLow() - 500 >= FEW_STEPS) {
            suggestions.add("meal-bolus.steps-low: %d → %d".formatted(r.getStepsLow(), r.getStepsLow() - 500));
            reason += "; kroki %d-%d: hipo %s%% vs %s%% poniżej %d".formatted(FEW_STEPS, r.getStepsLow(),
                                                                             Stats.r1(hypoPct(some)),
                                                                             Stats.r1(hypoPct(few)), FEW_STEPS);
        }
        return new ActivityStats(groups, signal, reason, suggestions);
    }

    private static void factor(List<String> suggestions, String key, double current, double step) {
        double next = Math.max(0.5, Math.min(1.0, round(current + step)));
        if (Math.abs(next - current) > 1e-9) {
            suggestions.add("%s: %s → %s".formatted(key, format(current), format(next)));
        }
    }

    private static StepsGroup group(String name, List<MealDose> meals) {
        return new StepsGroup(name, meals.size(), meals.isEmpty() ? null : Stats.r1(hypoPct(meals)),
                              Stats.r1(Stats.median(meals.stream()
                                                         .map(MealDose::peakRise)
                                                         .filter(Objects::nonNull)
                                                         .map(Integer::doubleValue)
                                                         .toList())));
    }

    static WindowStats window(String window, String key, double fraction, List<MealDose> meals) {
        if (meals.isEmpty()) {
            return new WindowStats(window, key, fraction, 0, null, null, null, "za mało danych", null);
        }
        double hypo = hypoPct(meals);
        Double peak = Stats.median(meals.stream()
                                        .map(MealDose::peakRise)
                                        .filter(Objects::nonNull)
                                        .map(Integer::doubleValue)
                                        .toList());
        Double ratio = Stats.median(meals.stream()
                                         .map(MealDose::carbRatio)
                                         .filter(Objects::nonNull)
                                         .toList());
        String signal = "bez zmian";
        Double suggested = null;
        if (meals.size() < MIN_MEALS) {
            signal = "za mało danych";
        } else if (hypo >= HYPO_HIGH_PCT || (ratio != null && ratio < RATIO_LOW)) {
            suggested = Math.max(FRACTION_MIN, round(fraction - STEP));
        } else if (hypo <= HYPO_LOW_PCT && peak != null && peak >= PEAK_HIGH && (ratio == null || ratio >= 1)) {
            suggested = Math.min(FRACTION_MAX, round(fraction + STEP));
        }
        if (suggested != null && Math.abs(suggested - fraction) < 1e-9) {
            suggested = null;
            signal = "bez zmian (granica %s-%s)".formatted(format(FRACTION_MIN), format(FRACTION_MAX));
        } else if (suggested != null) {
            signal = suggested < fraction ? "zmniejszyć" : "zwiększyć";
        }
        return new WindowStats(window, key, fraction, meals.size(), Stats.r1(hypo), Stats.r1(peak), Stats.r2(ratio),
                               signal, suggested);
    }

    static String describe(MealBolusProperties r) {
        return ("dawka (bilans, AD-20) = zapotrzebowanie z węglowodanów ostatnich 7 h na krzywej insuliny × część pory (meal-bolus.fraction-breakfast %s, meal-bolus.fraction-lunch %s, meal-bolus.fraction-dinner %s, meal-bolus.fraction-late %s)"
                + " + (BG − cel) / ISF + trend 15 min rzutowany na %d min (maks. ±%s mg/dl) / ISF − "
                + "meal-bolus.iob-weight %s × (IOB z bolusów i SMB + max(0, IOB bazy)); IC z profilem i jego %%, ISF i cel z pętli; "
                + "0 U poniżej %s mg/dl albo przy prognozie < %s, × %s poniżej %s i spada, maks. %s × zapotrzebowanie; "
                + "ruch: kroki z ostatniej godziny (telefon, Health Connect przez Home Assistant) od "
                + "meal-bolus.steps-low %d → część posiłkowa × meal-bolus.activity-factor-low %s, od "
                + "meal-bolus.steps-high %d → × meal-bolus.activity-factor-high %s, nie przy celu pętli ≥ %s "
                + "(cel tymczasowy Aktywność); włączone: %s")
                .formatted(format(r.getFractionBreakfast()), format(r.getFractionLunch()),
                           format(r.getFractionDinner()), format(r.getFractionLate()), r.getTrendHorizonMinutes(),
                           format(r.getTrendCap()), format(r.getIobWeight()), format(r.getNoBolusBelow()),
                           format(r.getPredictedLow()), format(r.getFallingFactor()), format(r.getFallingBelow()),
                           format(r.getCapFactor()), r.getStepsLow(), format(r.getActivityFactorLow()),
                           r.getStepsHigh(), format(r.getActivityFactorHigh()), format(r.getActivityTargetFrom()),
                           r.isEnabled() ? "tak" : "nie (dawka = węglowodany / ICR)");
    }

    private static List<MealDose> filter(List<MealDose> meals, Predicate<MealDose> p) {
        return meals.stream()
                    .filter(p)
                    .toList();
    }

    private static double hypoPct(List<MealDose> meals) {
        return meals.isEmpty() ? 0 : 100.0 * meals.stream()
                                                  .filter(MealDose::hypo)
                                                  .count() / meals.size();
    }

    private static double nz(Double value) {
        return value == null ? 0 : value;
    }

    private static double round(double value) {
        return Math.round(value * 100) / 100.0;
    }

    public static String format(double value) {
        double r = round(value);
        return r == Math.rint(r) && Math.abs(r) >= 10 ? String.valueOf((long) r) : String.valueOf(r);
    }
}
