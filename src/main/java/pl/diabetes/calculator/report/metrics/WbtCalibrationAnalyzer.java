package pl.diabetes.calculator.report.metrics;

import pl.diabetes.calculator.config.WbtEcarbsProperties;
import pl.diabetes.calculator.report.data.ReportData;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * How meals with WBT went before and after the current {@code wbt-ecarbs} rules (docs §8.12, AD-15), so the weekly
 * report can tune {@code wbt-ecarbs.*} in application.yml. Compares meals of the 28 days before {@link WbtEcarbsProperties#getSince()}
 * with meals since then: hypo in 6 h and the loop's COB at its start, highest COB, late rise (3-6 h), loop insulin
 * above plan. The code signal needs {@link #MIN_MEALS} meals of at least 1 WBT under the current rules. The model
 * parameters ({@code factor}, {@code per-wbt}, {@code low-carb}) come from {@link EcarbsModelFitter}: with enough meals
 * its suggestions replace the late-rise rule; hypos with high COB always win and allow only decreases.
 */
public final class WbtCalibrationAnalyzer {

    /** Meals of at least 1 WBT under the current rules before the code gives a signal. */
    static final int MIN_MEALS = 8;
    static final double HYPO_HIGH_PCT = 20;
    static final double HYPO_LOW_PCT = 10;
    static final double COB_AT_LOW_HIGH = 30;
    static final double LATE_RISE_HIGH = 60;
    static final double FACTOR_STEP = 0.1;
    private static final long DAYS_BEFORE = 28;

    private WbtCalibrationAnalyzer() {
    }

    /**
     * @param period          "przed zmianą" (28 days before the rules' first day) or "po zmianie"
     * @param group           WBT band of the meal
     * @param hypo6hPct       % of meals with a reading below 70 in 0-6 h
     * @param medianCobAtLow  median AAPS COB at the first reading below 70 (meals with such a reading), g
     * @param medianMaxCob6h  median of the highest AAPS COB in 0-6 h, g
     * @param medianLateRise  median rise 3-6 h, mg/dl (too little insulin for fat/protein when high)
     * @param medianLoopExtra median loop insulin above the plan in 5 h (SMB + temp basal), U
     */
    public record PeriodStats(String period, String group, int meals, Double hypo6hPct, Double medianCobAtLow,
                              Double medianMaxCob6h, Double medianPeakRise, Double medianLateRise,
                              Double medianLoopExtra, Double hyperPct) {
    }

    /**
     * @param rules        the current rules with their application.yml keys
     * @param since        first day of the current rules
     * @param mealsAfter   meals of at least 1 WBT under the current rules
     * @param signal       code signal: "za mało danych", "bez zmian", "zmniejszyć factor", "zwiększyć factor",
     *                     "dopasować model"
     * @param suggestion   the variables and values for the signal, null for "za mało danych" and "bez zmian"
     * @param reason       numbers behind the signal
     * @param fit          the model fitted to the meals of the last 28 days
     */
    public record WbtCalibration(String rules, String previousRules, String since, int mealsAfter, int minMeals,
                                 List<PeriodStats> periods, String signal, String suggestion, String reason,
                                 EcarbsModelFitter.Fit fit) {
    }

    public static WbtCalibration analyze(ReportData data, List<MealOutcome> outcomes, WbtEcarbsProperties rules) {
        long since = data.startOfDay(rules.getSince());
        long before = since - DAYS_BEFORE * ReportData.DAY;
        List<MealOutcome> old = outcomes.stream()
                                        .filter(m -> m.startMillis() >= before && m.startMillis() < since)
                                        .toList();
        List<MealOutcome> now = outcomes.stream()
                                        .filter(m -> m.startMillis() >= since)
                                        .toList();
        List<PeriodStats> periods = new ArrayList<>();
        for (String[] p : new String[][]{{"przed zmianą", "old"}, {"po zmianie", "new"}}) {
            List<MealOutcome> meals = p[1].equals("old") ? old : now;
            add(periods, p[0], "co najmniej 1 WBT", meals, m -> m.wbt() >= 1);
            add(periods, p[0], "1-2 WBT", meals, m -> m.wbt() >= 1 && m.wbt() <= 2);
            add(periods, p[0], "ponad 2 WBT", meals, m -> m.wbt() > 2);
            add(periods, p[0], "poniżej 1 WBT" + (p[1].equals("new") ? " (bez eCarbs)" : ""), meals,
                m -> m.wbt() > 0 && m.wbt() < 1);
        }
        List<MealOutcome> after = now.stream()
                                     .filter(m -> m.wbt() >= 1)
                                     .toList();
        PeriodStats a = stats("po zmianie", "co najmniej 1 WBT", after);
        String signal;
        String suggestion = null;
        String reason;
        if (after.size() < MIN_MEALS) {
            signal = "za mało danych";
            reason = "%d z %d posiłków z co najmniej 1 WBT od %s".formatted(after.size(), MIN_MEALS,
                                                                            rules.getSince());
        } else {
            double hypo = a.hypo6hPct() == null ? 0 : a.hypo6hPct();
            Double cobAtLow = a.medianCobAtLow();
            Double late = a.medianLateRise();
            reason = "%d posiłków: hipo w 6 h %s%%, COB przy hipo (mediana) %s g, najwyższe COB (mediana) %s g, "
                     .formatted(after.size(), a.hypo6hPct(), cobAtLow, a.medianMaxCob6h())
                     + "wzrost 3-6 h (mediana) %s mg/dl".formatted(late);
            if (hypo >= HYPO_HIGH_PCT && cobAtLow != null && cobAtLow >= COB_AT_LOW_HIGH) {
                signal = "zmniejszyć factor";
                suggestion = factor(rules.getFactor() - FACTOR_STEP, rules);
            } else if (hypo <= HYPO_LOW_PCT && late != null && late >= LATE_RISE_HIGH) {
                signal = "zwiększyć factor";
                suggestion = factor(rules.getFactor() + FACTOR_STEP, rules);
            } else {
                signal = "bez zmian";
            }
            if (suggestion != null && suggestion.endsWith(": " + format(rules.getFactor()))) {
                signal = "bez zmian";
                suggestion = null;
                reason += " (factor jest już na granicy %s-%s)".formatted(format(rules.getMinFactor()),
                                                                          format(rules.getMaxFactor()));
            }
        }
        boolean hypoOverride = "zmniejszyć factor".equals(signal);
        EcarbsModelFitter.Fit fit = EcarbsModelFitter.analyze(data, rules, hypoOverride);
        if (hypoOverride) {
            List<String> decreases = fit.suggestions();
            suggestion = decreases.isEmpty() ? suggestion : String.join(", ", decreases);
        } else if (fit.meals() >= EcarbsModelFitter.MIN_MEALS) {
            List<String> changes = fit.suggestions();
            signal = changes.isEmpty() ? "bez zmian" : "dopasować model";
            suggestion = changes.isEmpty() ? null : String.join(", ", changes);
            reason = (reason == null ? "" : reason + "; ") + "dopasowanie z %d posiłków (%s)".formatted(fit.meals(),
                                                                                                      fit.confidence());
        }
        return new WbtCalibration(describe(rules), "do " + rules.getSince()
                                                                .minusDays(1)
                                                   + ": 100% WBT (1 WBT = 10 g), start 30 min po posiłku, "
                                                   + "30 min + 1 h na WBT (maks. 6 h)", rules.getSince()
                                                                                             .toString(),
                                  after.size(), MIN_MEALS, periods, signal, suggestion, reason, fit);
    }

    static String describe(WbtEcarbsProperties r) {
        return ("wbt-ecarbs.factor: %s (do AAPS idzie %d%% WBT posiłku 2 WBT z co najmniej %s g węglowodanów), "
                + "wbt-ecarbs.per-wbt: %s (na każde WBT powyżej 2), wbt-ecarbs.low-carb: %s (dodatek dla posiłku bez "
                + "węglowodanów, malejący do 0 przy wbt-ecarbs.carb-ref: %s g), wbt-ecarbs.min-factor/max-factor: "
                + "%s-%s; wbt-ecarbs.start-delay: %s (start po %d min od pierwszego produktu), wbt-ecarbs.min-wbt: %s "
                + "(mniej WBT: bez eCarbs); czas %d min + %d min na WBT, %d-%d min")
                .formatted(format(r.getFactor()), Math.round(r.getFactor() * 100), format(r.getCarbRef()),
                           format(r.getPerWbt()), format(r.getLowCarb()), format(r.getCarbRef()),
                           format(r.getMinFactor()), format(r.getMaxFactor()), r.getStartDelay(), r.getStartDelay()
                                                                                                  .toMinutes(),
                           format(r.getMinWbt()), r.getBaseMinutes(), r.getMinutesPerWbt(),
                           r.getBaseMinutes() + r.getMinutesPerWbt(), r.getMaxMinutes());
    }

    private static String factor(double value, WbtEcarbsProperties rules) {
        return "wbt-ecarbs.factor: " + format(Math.max(rules.getMinFactor(), Math.min(rules.getMaxFactor(), value)));
    }

    private static String format(double value) {
        return String.valueOf(Math.round(value * 100) / 100.0);
    }

    private static void add(List<PeriodStats> result, String period, String group, List<MealOutcome> meals,
                            Predicate<MealOutcome> filter) {
        List<MealOutcome> in = meals.stream()
                                    .filter(filter)
                                    .toList();
        if (!in.isEmpty()) {
            result.add(stats(period, group, in));
        }
    }

    static PeriodStats stats(String period, String group, List<MealOutcome> meals) {
        if (meals.isEmpty()) {
            return new PeriodStats(period, group, 0, null, null, null, null, null, null, null);
        }
        return new PeriodStats(period, group, meals.size(),
                               Stats.r1(100.0 * meals.stream()
                                                     .filter(MealOutcome::hypo6h)
                                                     .count() / meals.size()),
                               median(meals, MealOutcome::cobAtLow), median(meals, MealOutcome::maxCob6h),
                               median(meals, m -> m.peakRise() == null ? null : m.peakRise()
                                                                                 .doubleValue()),
                               median(meals, m -> m.lateRise() == null ? null : m.lateRise()
                                                                                 .doubleValue()),
                               median(meals, MealOutcome::insulinLoopExtra),
                               Stats.r1(100.0 * meals.stream()
                                                     .filter(MealOutcome::hyper)
                                                     .count() / meals.size()));
    }

    private static Double median(List<MealOutcome> meals, java.util.function.Function<MealOutcome, Double> value) {
        return Stats.r1(Stats.median(meals.stream()
                                          .map(value)
                                          .filter(Objects::nonNull)
                                          .toList()));
    }
}
