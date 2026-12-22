package pl.diabetes.calculator.report.metrics;

import pl.diabetes.calculator.model.nightscout.response.Treatment;
import pl.diabetes.calculator.report.data.InsulinConfig;
import pl.diabetes.calculator.report.data.InsulinDelivery;
import pl.diabetes.calculator.report.data.MealEpisode;
import pl.diabetes.calculator.report.data.ProfileTimeline;
import pl.diabetes.calculator.report.data.ReportData;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Hints for basal, carb ratio, target and ISF, a simplified Autotune for a closed loop, in <b>one-hour periods</b>
 * (AAPS profiles are set per hour). Each hour's hint pools the hour with its neighbours (h−1, h, h+1), so single
 * hours are not too noisy; the hints are then merged into ranges of hours with the same direction.
 * <ul>
 *     <li>basal: in fasting hours (no carbs for 4 h, no extended carbs running, no bolus for 4 h, no activity or hypo
 *     temporary target) how much insulin the loop delivered (temp basal + SMB) compared with the plan, and how
 *     glucose drifted. A loop that keeps adding insulin at 3:00 means the planned basal at 3:00 is too low.</li>
 *     <li>carb ratio: the median effective / logged carbs of meal blocks (up to 3 meals less than 4 h apart, counted
 *     once through their biggest meal) by the hour the block started</li>
 *     <li>target: time below 70 and above 180 and the median of the hour's readings, against the profile target</li>
 *     <li>ISF: with Dynamic ISF on, AAPS computes ISF from the total daily dose and uses the profile ISF only as a
 *     fallback, so there is no profile ISF hint; otherwise manual corrections without carbs 3 h before and 4 h
 *     after, observed drop per unit vs the profile (whole day: corrections are rare in a closed loop)</li>
 * </ul>
 * Every hint states direction, size, sample count and confidence; the user decides.
 */
public final class SettingsSignalsCalculator {

    static final int MIN_SAMPLES = 5;
    static final int HIGH_CONFIDENCE_SAMPLES = 10;
    private static final long HOUR = 3_600_000L;
    /** Readings in one hour of one day that count the day as covered (12 per hour at 5 minutes). */
    private static final int MIN_READINGS_PER_HOUR = 6;
    /** Hypo share of an hour (consensus target for the whole day) above which the target should go up. */
    static final double TARGET_TBR_PCT = 4.0;
    static final int TARGET_STEP_MGDL = 10;
    static final int MIN_TARGET_MGDL = 80;

    public record Signal(String area, String period, String direction, Double changePct, int samples,
                         String confidence, String details) {
    }

    /** Raw medians of the fasting hours of one clock hour (no pooling), for the details tool. */
    public record BasalHour(int hour, int fastingHours, Double deliveredToPlannedRatio, Double glucoseDriftPerHour,
                            Double plannedBasal) {
    }

    /**
     * One clock hour for the agent: the profile now (scaled by the percentage), what happened in the hour over the
     * settings period and the hint per area. Glucose and loop numbers are of the hour itself; the hints pool h−1..h+1.
     *
     * @param basal               profile basal U/h at hh:00
     * @param carbRatio           profile IC g/U
     * @param isf                 profile ISF mg/dl/U (with Dynamic ISF only a fallback)
     * @param fastingHours        fasting hours (h−1..h+1) behind the basal hint
     * @param deliveredToPlanned  median (temp basal + SMB) / planned basal in those fasting hours
     * @param driftMgdlPerHour    median glucose drift in those fasting hours
     * @param mealBlocks          meal blocks started in h−1..h+1 behind the IC hint
     * @param effectiveToLogged   their median effective / logged carbs
     * @param glucoseDays         days with at least half an hour of readings in this hour
     * @param tbrPct              % of readings below 70 in this hour
     * @param tarPct              % of readings above 180 in this hour
     * @param loopAutosens        median autosens ratio of the loop runs in this hour (last 28 days)
     * @param loopIsfToProfile    median ISF used by the loop / profile ISF in this hour
     */
    public record HourRow(int hour, Double basal, Double carbRatio, Double isf, Double targetLow, Double targetHigh,
                          int fastingHours, Double deliveredToPlanned, Double driftMgdlPerHour, String basalHint,
                          int mealBlocks, Double effectiveToLogged, String carbRatioHint, int glucoseDays,
                          Double p10, Double median, Double p90, Double tbrPct, Double tarPct, String targetHint,
                          Double loopAutosens, Double loopIsfToProfile) {
    }

    /**
     * @param hours      the 24 hours (one row each)
     * @param signals    the hints merged into ranges of hours, plus ISF
     * @param dynamicIsf Dynamic ISF on (from the loop's devicestatus): no profile ISF hint
     */
    public record SettingsSignals(List<BasalHour> basalHours, List<HourRow> hours, List<Signal> signals,
                                  Double dawnRise, int dawnNights, boolean dynamicIsf) {

        public SettingsSignals(List<BasalHour> basalHours, List<Signal> signals, Double dawnRise, int dawnNights) {
            this(basalHours, List.of(), signals, dawnRise, dawnNights, false);
        }
    }

    private SettingsSignalsCalculator() {
    }

    public static SettingsSignals calculate(ReportData data, List<MealOutcome> outcomes, long from, long to) {
        return calculate(data, outcomes, from, to, null);
    }

    /** {@code loop} gives Dynamic ISF on/off and the loop columns; null = unknown (no loop data). */
    public static SettingsSignals calculate(ReportData data, List<MealOutcome> outcomes, long from, long to,
                                            LoopStateAnalyzer.LoopAnalysis loop) {
        boolean dynamicIsf = loop != null && loop.dynamicIsf();
        Fasting fasting = fastingSamples(data, from, to);
        List<BasalHour> basalHours = fasting.medians();
        List<Signal> basal = new ArrayList<>();
        List<Signal> ic = new ArrayList<>();
        List<Signal> target = new ArrayList<>();
        List<HourRow> rows = new ArrayList<>();
        List<List<Integer>> readings = readingsByHour(data, from, to);
        int[] glucoseDays = glucoseDaysByHour(data, from, to);
        List<ProfileTimeline.HourValues> profile = data.profiles()
                                                       .day(data.localDate(to - 1));
        for (int h = 0; h < 24; h++) {
            List<Double> ratios = new ArrayList<>();
            List<Double> drifts = new ArrayList<>();
            List<Double> carbRatios = new ArrayList<>();
            List<Integer> windowReadings = new ArrayList<>();
            for (int d = -1; d <= 1; d++) {
                int w = Math.floorMod(h + d, 24);
                ratios.addAll(fasting.ratios()
                                     .get(w));
                drifts.addAll(fasting.drifts()
                                     .get(w));
                windowReadings.addAll(readings.get(w));
                for (MealOutcome o : outcomes) {
                    if (o.carbRatio() != null && o.blockLead() && o.blockMeals() <= 3 && hourOf(data,
                                                                                                o.startMillis()) == w) {
                        carbRatios.add(o.carbRatio());
                    }
                }
            }
            ProfileTimeline.HourValues p = profile.isEmpty() ? null : profile.get(h);
            Signal b = basalSignal(h, ratios, drifts);
            Signal c = carbRatioSignal(h, carbRatios);
            Signal t = targetSignal(h, windowReadings, glucoseDays[h], p);
            basal.add(b);
            ic.add(c);
            target.add(t);
            double[] hourValues = readings.get(h)
                                          .stream()
                                          .mapToDouble(Integer::doubleValue)
                                          .toArray();
            LoopStateAnalyzer.LoopBlock lb = loop == null || loop.blocks()
                                                                 .size() != 24 ? null : loop.blocks()
                                                                                            .get(h);
            rows.add(new HourRow(h, p == null ? null : p.basal(), p == null ? null : p.carbRatio(),
                                 p == null ? null : p.sensitivity(), p == null ? null : p.targetLow(),
                                 p == null ? null : p.targetHigh(), ratios.size(),
                                 Stats.r2(Stats.median(ratios)), Stats.r1(Stats.median(drifts)), hint(b),
                                 carbRatios.size(), Stats.r2(Stats.median(carbRatios)), hint(c), glucoseDays[h],
                                 Stats.r1(Stats.percentile(hourValues, 10)), Stats.r1(Stats.median(hourValues)),
                                 Stats.r1(Stats.percentile(hourValues, 90)), pct(readings.get(h), v -> v < 70),
                                 pct(readings.get(h), v -> v > 180), hint(t),
                                 lb == null ? null : lb.sensitivityRatio(), lb == null ? null : lb.isfToProfile()));
        }
        List<Signal> signals = new ArrayList<>();
        signals.addAll(merge(basal));
        signals.addAll(merge(ic));
        signals.addAll(merge(target));
        signals.add(dynamicIsf ? dynamicIsfSignal() : isfSignal(data, from, to));
        signals.removeIf(java.util.Objects::isNull);
        double[] dawn = dawnRises(data, from, to);
        return new SettingsSignals(basalHours, rows, signals, Stats.r1(Stats.median(dawn)), dawn.length, dynamicIsf);
    }

    private static int hourOf(ReportData data, long millis) {
        return Instant.ofEpochMilli(millis)
                      .atZone(data.zone())
                      .getHour();
    }

    /** "zmniejszyć 12%" / "bez zmian" / "brak danych" for the hour row. */
    private static String hint(Signal s) {
        if (s.changePct() != null) {
            return s.direction() + " " + Math.round(s.changePct()) + "%";
        }
        return s.direction();
    }

    private static Double pct(List<Integer> values, java.util.function.IntPredicate test) {
        if (values.isEmpty()) {
            return null;
        }
        return Stats.r1(values.stream()
                              .filter(test::test)
                              .count() * 100.0 / values.size());
    }

    private static List<List<Integer>> readingsByHour(ReportData data, long from, long to) {
        List<List<Integer>> result = new ArrayList<>();
        for (int h = 0; h < 24; h++) {
            result.add(new ArrayList<>());
        }
        var g = data.glucose();
        for (int i = 0; i < g.size(); i++) {
            long t = g.time(i);
            if (t >= from && t < to) {
                result.get(hourOf(data, t))
                      .add(g.value(i));
            }
        }
        return result;
    }

    private static int[] glucoseDaysByHour(ReportData data, long from, long to) {
        int[] days = new int[24];
        for (var day = data.localDate(Math.max(from, data.dataStartMillis())); data.startOfDay(day) < to; day =
                day.plusDays(1)) {
            for (int h = 0; h < 24; h++) {
                long hs = data.atHour(day, h);
                long he = h == 23 ? data.startOfDay(day.plusDays(1)) : data.atHour(day, h + 1);
                if (hs < he && hs >= from && he <= to && data.glucose()
                                                             .values(hs, he).length >= MIN_READINGS_PER_HOUR) {
                    days[h]++;
                }
            }
        }
        return days;
    }

    /** Per clock hour: each fasting hour's (temp basal + SMB) / plan, glucose drift and planned basal. */
    private record Fasting(List<List<Double>> ratios, List<List<Double>> drifts, List<List<Double>> planned) {

        List<BasalHour> medians() {
            List<BasalHour> result = new ArrayList<>();
            for (int h = 0; h < 24; h++) {
                result.add(new BasalHour(h, ratios.get(h)
                                                  .size(), Stats.r2(Stats.median(ratios.get(h))),
                                         Stats.r1(Stats.median(drifts.get(h))), Stats.r2(Stats.mean(planned.get(h)))));
            }
            return result;
        }
    }

    static Fasting fastingSamples(ReportData data, long from, long to) {
        List<List<Double>> ratios = new ArrayList<>();
        List<List<Double>> drifts = new ArrayList<>();
        List<List<Double>> planned = new ArrayList<>();
        for (int h = 0; h < 24; h++) {
            ratios.add(new ArrayList<>());
            drifts.add(new ArrayList<>());
            planned.add(new ArrayList<>());
        }
        long first = Math.max(from, data.dataStartMillis());
        first = first - Math.floorMod(first, HOUR) + HOUR;
        for (long h = first; h + HOUR <= to; h += HOUR) {
            if (!fasting(data, h, h + HOUR)) {
                continue;
            }
            InsulinDelivery.Sum sum = data.insulin()
                                          .sum(h, h + HOUR);
            if (sum.scheduled <= 0) {
                continue;
            }
            Double drift = data.glucose()
                               .slopePerHour(h, h + HOUR);
            if (drift == null) {
                continue;
            }
            int hour = hourOf(data, h);
            ratios.get(hour)
                  .add((sum.delivered + sum.smb) / sum.scheduled);
            drifts.get(hour)
                  .add(drift);
            planned.get(hour)
                   .add(sum.scheduled);
        }
        return new Fasting(ratios, drifts, planned);
    }

    /** No carbs in the last 4 h or during the hour, no extended carbs running, no manual bolus in 4 h, no TT. */
    static boolean fasting(ReportData data, long from, long to) {
        for (MealEpisode m : data.meals()) {
            long carbsEnd = m.start() + Math.round(m.extendedMinutes() * 60_000) + 2 * HOUR;
            if (m.start() < to && (m.start() > from - 4 * HOUR || carbsEnd > from)) {
                return false;
            }
        }
        for (Treatment t : data.treatments()) {
            if (t.getDate() == null || !t.valid()) {
                continue;
            }
            if (t.getInsulin() != null && t.getInsulin() > 0 && !t.isSmb() && t.getDate() > from - 4 * HOUR
                    && t.getDate() < to) {
                return false;
            }
            if (t.is("Temporary Target") && t.getDate() < to && t.getDate() + t.durationMillis() > from
                    && t.getReason() != null && !t.getReason()
                                                  .toLowerCase()
                                                  .contains("eating")) {
                return false; // activity or hypo target changes what the loop does
            }
            if (t.is("Exercise") && t.getDate() < to && t.getDate() + Math.max(t.durationMillis(), HOUR) > from) {
                return false;
            }
        }
        return true;
    }

    private static String period(int hour) {
        return "%02d:00-%02d:00".formatted(hour, hour + 1);
    }

    /** The basal hint of one hour from the pooled fasting hours h−1..h+1. */
    static Signal basalSignal(int hour, List<Double> ratios, List<Double> drifts) {
        int samples = ratios.size();
        if (samples < MIN_SAMPLES) {
            return new Signal("baza", period(hour), "brak danych", null, samples, "brak",
                              "za mało godzin na czczo");
        }
        double ratio = Stats.median(ratios);
        double drift = Stats.median(drifts);
        String direction;
        Double change = null;
        if (ratio > 1.15 || (ratio > 1.05 && drift > 10)) {
            direction = "zwiększyć";
            change = Math.min(20, (ratio - 1) * 100 * 0.5 + Math.max(0, drift) * 0.3);
        } else if (ratio < 0.85 || (ratio < 0.95 && drift < -10)) {
            direction = "zmniejszyć";
            change = Math.min(20, (1 - ratio) * 100 * 0.5 + Math.max(0, -drift) * 0.3);
        } else {
            direction = "bez zmian";
        }
        return new Signal("baza", period(hour), direction, Stats.r1(change), samples, confidence(samples),
                          "podano %.0f%% planu, dryf %+.0f mg/dl/h".formatted(ratio * 100, drift));
    }

    /** The IC hint of one hour from the meal blocks started in h−1..h+1. */
    static Signal carbRatioSignal(int hour, List<Double> ratios) {
        if (ratios.size() < MIN_SAMPLES) {
            return new Signal("IC", period(hour), "brak danych", null, ratios.size(), "brak",
                              "za mało bloków posiłków z pełnymi danymi");
        }
        double ratio = Stats.median(ratios);
        String direction = "bez zmian";
        Double change = null;
        if (ratio > 1.15) {
            // more insulin needed per gram: IC (g/U) down
            direction = "zmniejszyć (więcej insuliny na posiłek)";
            change = Math.min(20, (1 - 1 / ratio) * 100);
        } else if (ratio < 0.85) {
            direction = "zwiększyć (mniej insuliny na posiłek)";
            change = Math.min(20, (1 / ratio - 1) * 100);
        }
        return new Signal("IC", period(hour), direction, Stats.r1(change), ratios.size(), confidence(ratios.size()),
                          "efektywne/zalogowane %.2f".formatted(ratio));
    }

    /**
     * The target hint of one hour from the readings of h−1..h+1: too many lows → raise the target by
     * {@link #TARGET_STEP_MGDL}; hardly any lows but long highs well above the target → lower it (never below
     * {@link #MIN_TARGET_MGDL}). {@code days} = days with readings in the hour.
     */
    static Signal targetSignal(int hour, List<Integer> readings, int days, ProfileTimeline.HourValues profile) {
        if (days < MIN_SAMPLES || readings.isEmpty()) {
            return new Signal("cel", period(hour), "brak danych", null, days, "brak", "za mało dni z odczytami CGM");
        }
        double tbr = readings.stream()
                             .filter(v -> v < 70)
                             .count() * 100.0 / readings.size();
        double tar = readings.stream()
                             .filter(v -> v > 180)
                             .count() * 100.0 / readings.size();
        double median = Stats.median(readings.stream()
                                             .map(Integer::doubleValue)
                                             .toList());
        String details = "<70: %.1f%%, >180: %.1f%%, mediana %.0f".formatted(tbr, tar, median);
        Double low = profile == null ? null : profile.targetLow();
        Double high = profile == null ? null : profile.targetHigh();
        if (tbr >= TARGET_TBR_PCT) {
            return new Signal("cel", period(hour), "podnieść o %d mg/dl".formatted(TARGET_STEP_MGDL), null, days,
                              confidence(days), details);
        }
        if (low != null && tbr < 1 && tar > 25 && median > (low + (high == null ? low : high)) / 2 + 30
                && low - TARGET_STEP_MGDL >= MIN_TARGET_MGDL) {
            return new Signal("cel", period(hour), "obniżyć o %d mg/dl".formatted(TARGET_STEP_MGDL), null, days,
                              confidence(days), details);
        }
        return new Signal("cel", period(hour), "bez zmian", null, days, confidence(days), details);
    }

    /**
     * Neighbouring hours with the same direction as one range ("03:00-06:00"): change = median of the hours, samples
     * and confidence = the weakest hour, details = per hour.
     */
    static List<Signal> merge(List<Signal> hourly) {
        List<Signal> result = new ArrayList<>();
        int i = 0;
        while (i < hourly.size()) {
            int j = i;
            while (j + 1 < hourly.size() && hourly.get(j + 1)
                                                  .direction()
                                                  .equals(hourly.get(i)
                                                                .direction())) {
                j++;
            }
            List<Signal> run = hourly.subList(i, j + 1);
            Signal first = run.get(0);
            List<Double> changes = run.stream()
                                      .map(Signal::changePct)
                                      .filter(java.util.Objects::nonNull)
                                      .toList();
            int samples = run.stream()
                             .mapToInt(Signal::samples)
                             .min()
                             .orElse(0);
            String confidence = run.stream()
                                   .map(Signal::confidence)
                                   .reduce((a, b) -> rank(a) <= rank(b) ? a : b)
                                   .orElse("brak");
            String details = "brak danych".equals(first.direction()) ? first.details() : run.stream()
                                                                                            .map(s -> s.period()
                                                                                                       .substring(0, 2)
                                                                                                    + ": " + s.details())
                                                                                            .reduce((a, b) -> a + "; " + b)
                                                                                            .orElse("");
            String period = "%s-%s".formatted(first.period()
                                                   .substring(0, 5), "%02d:00".formatted((j + 1) % 24 == 0 ? 24
                    : j + 1));
            result.add(new Signal(first.area(), period, first.direction(),
                                  changes.isEmpty() ? null : Stats.r1(Stats.median(changes)), samples, confidence,
                                  details));
            i = j + 1;
        }
        return result;
    }

    private static int rank(String confidence) {
        return switch (confidence) {
            case "wysoka" -> 3;
            case "średnia" -> 2;
            case "niska" -> 1;
            default -> 0;
        };
    }

    static Signal dynamicIsfSignal() {
        return new Signal("ISF", "cała doba", "nie dotyczy (Dynamic ISF)", null, 0, "brak",
                          "Dynamic ISF jest włączony: AAPS liczy ISF z dziennej dawki insuliny (TDD) i glikemii, a ISF "
                                  + "profilu używa tylko awaryjnie. Siłę korekt zmienia współczynnik Dynamic ISF "
                                  + "(ApsDynIsfAdjustmentFactor), procent profilu albo cel.");
    }

    static Signal isfSignal(ReportData data, long from, long to) {
        List<Double> ratios = new ArrayList<>();
        ProfileTimeline profiles = data.profiles();
        if (!profiles.hasProfile()) {
            return null;
        }
        for (Treatment t : data.treatments()) {
            if (!t.valid() || t.getDate() == null || t.getDate() < from || t.getDate() >= to || t.isSmb()
                    || t.getInsulin() == null || t.getInsulin() < 0.5) {
                continue;
            }
            long s = t.getDate();
            boolean carbsNear = data.meals()
                                    .stream()
                                    .anyMatch(m -> m.start() > s - 3 * HOUR && m.start() < s + 4 * HOUR);
            Integer start = data.glucose()
                                .near(s);
            Integer end = data.glucose()
                              .near(s + 4 * HOUR);
            if (carbsNear || start == null || end == null || start < 150) {
                continue;
            }
            double insulin = data.insulin()
                                 .sum(s - 5 * 60_000L, s + 4 * HOUR)
                                 .aboveScheduled();
            if (insulin <= 0.3) {
                continue;
            }
            double observed = (start - end) / insulin;
            ratios.add(observed / profiles.at(s)
                                          .sensitivity());
        }
        if (ratios.size() < MIN_SAMPLES) {
            return new Signal("ISF", "cała doba", "brak danych", null, ratios.size(), "brak",
                              "za mało korekt bez węglowodanów (pętla robi większość korekt przez SMB)");
        }
        double ratio = Stats.median(ratios);
        String direction = ratio > 1.2 ? "zwiększyć (insulina działa mocniej)"
                : ratio < 0.8 ? "zmniejszyć (insulina działa słabiej)" : "bez zmian";
        Double change = ratio > 1.2 || ratio < 0.8 ? Math.min(20, Math.abs(ratio - 1) * 100 * 0.5) : null;
        return new Signal("ISF", "cała doba", direction, Stats.r1(change), ratios.size(), "niska",
                          "obserwowany spadek na 1 U = %.0f%% ISF z profilu (przy pętli zamkniętej sygnał słaby)".formatted(
                                  ratio * 100));
    }

    /** Glucose 7:00 minus 3:00 on nights without carbs after 23:00 (dawn phenomenon). */
    static double[] dawnRises(ReportData data, long from, long to) {
        List<Double> rises = new ArrayList<>();
        for (var day = data.localDate(Math.max(from, data.dataStartMillis())); data.startOfDay(day) < to; day =
                day.plusDays(1)) {
            long three = data.atHour(day, 3);
            long seven = data.atHour(day, 7);
            if (seven > to) {
                break;
            }
            long dayStart = data.startOfDay(day);
            boolean carbs = data.meals()
                                .stream()
                                .anyMatch(m -> m.start() > dayStart - HOUR && m.start() < seven);
            Integer a = data.glucose()
                            .near(three);
            Integer b = data.glucose()
                            .near(seven);
            if (!carbs && a != null && b != null) {
                rises.add((double) (b - a));
            }
        }
        return Stats.toArray(rises);
    }

    static String confidence(int samples) {
        return samples >= HIGH_CONFIDENCE_SAMPLES ? "średnia" : "niska";
    }

    /** The profile now (one moment), for the e-mail line. */
    public static Map<String, Object> currentProfile(ReportData data) {
        ProfileTimeline.Effective now = data.profiles()
                                            .hasProfile() ? data.profiles()
                                                                .at(data.endMillis()) : null;
        if (now == null) {
            return Map.of();
        }
        return Map.of("profil", now.name(), "procent", now.percentage(), "bazaTeraz", Stats.r2(now.basal()),
                      "icTeraz", Stats.r1(now.carbRatio()), "isfTeraz", Stats.r1(now.sensitivity()), "cel",
                      Stats.r1(now.targetLow()));
    }

    /**
     * The whole profile in effect at the period end for the agent: name, percentage, timeshift, insulin (from the AAPS
     * Profile Switch), DIA and the 24 hours (basal U/h, IC g/U, ISF mg/dl/U, target low/high mg/dl, already scaled by
     * the percentage).
     */
    public static Map<String, Object> profileForAgent(ReportData data) {
        ProfileTimeline profiles = data.profiles();
        if (!profiles.hasProfile()) {
            return Map.of("uwaga", "brak profilu w Nightscout");
        }
        long end = data.endMillis() - 1;
        ProfileTimeline.Effective now = profiles.at(end);
        ProfileTimeline.Switch active = profiles.activeSwitch(end);
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("nazwa", now.name());
        m.put("procent", now.percentage());
        m.put("przesuniecieGodzin", active == null ? 0 : active.timeshift());
        InsulinConfig insulin = profiles.insulinAt(end);
        if (insulin != null) {
            Map<String, Object> i = new java.util.LinkedHashMap<>();
            i.put("nazwa", insulin.label());
            i.put("diaGodzin", insulin.diaHours());
            i.put("szczytMinut", insulin.peakMinutes());
            i.put("stezenie", insulin.concentrationLabel());
            m.put("insulina", i);
        } else {
            m.put("insulina", "brak danych w Profile Switch (AAPS)");
        }
        m.put("diaGodzin", profiles.diaAt(end));
        List<ProfileTimeline.HourValues> day = profiles.day(data.localDate(end));
        m.put("bazaDobowaU", Stats.r2(day.stream()
                                         .map(ProfileTimeline.HourValues::basal)
                                         .filter(java.util.Objects::nonNull)
                                         .mapToDouble(Double::doubleValue)
                                         .sum()));
        m.put("godziny", day);
        return m;
    }
}
