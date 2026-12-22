package pl.diabetes.calculator.report.metrics;

import pl.diabetes.calculator.model.nightscout.response.Treatment;
import pl.diabetes.calculator.report.data.FoodPortion;
import pl.diabetes.calculator.report.data.GlucoseSeries;
import pl.diabetes.calculator.report.data.InsulinDelivery;
import pl.diabetes.calculator.report.data.MealEpisode;
import pl.diabetes.calculator.report.data.ProfileTimeline;
import pl.diabetes.calculator.report.data.ReportData;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Outcome of every meal, the foods that repeatedly do worse than their logged carbs suggest, the effect of meal
 * composition and of meal timing.
 * <p>
 * Effective carbs follow Autotune's idea: the carbs that explain what happened are
 * {@code insulin above the planned basal x IC + (glucose change) x IC / ISF}. Meals less than 4 h apart are one block
 * (from 30 min before the first to 5 h after the last meal), because their insulin and glucose overlap. It ignores
 * insulin on board at the start and insulin still acting at the end, so single values are rough; the median over
 * several meals is the signal. Each outcome shows the loop's IOB and COB at the start ({@code iobStart},
 * {@code cobStart}) so a meal started on top of earlier insulin or carbs can be read with care.
 */
public final class MealImpactAnalyzer {

    public static final long WINDOW = 5 * 3_600_000L;
    static final double RATIO_HIGH = 1.3;
    static final double RATIO_LOW = 0.7;
    static final int MIN_FOOD_MEALS = 3;
    /** Meals closer than this are one block for effective carbs. */
    static final long BLOCK_GAP = 4 * 3_600_000L;
    /** Longer blocks (a day of grazing) say little about single meals. */
    static final long MAX_BLOCK = 12 * 3_600_000L;
    /** Foods are judged only from blocks of at most this many meals. */
    static final int MAX_FOOD_BLOCK = 2;
    private static final long HOUR = 3_600_000L;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    public record FoodImpact(String food, int meals, int mealsAlone, Double medianCarbRatio,
                             Double medianCarbRatioAlone, Double medianPeakRise, Double medianLateRise,
                             Double hyperPct, Double hypoPct, Double meanCarbShare, String verdict) {
    }

    public record GroupStats(String group, int meals, Double medianPeakRise, Double medianLateRise,
                             Double medianCarbRatio, Double hyperPct, Double hypoPct) {
    }

    /**
     * @param hypoTreatments food eaten during a low ({@link #isHypoTreatment}); left out of {@code outcomes} and every
     *                       group, food and settings statistic (no normal bolus, the carbs only lift a low)
     */
    public record MealAnalysis(List<MealOutcome> outcomes, List<FoodImpact> foods, List<GroupStats> byWindow,
                               List<GroupStats> byHour, List<GroupStats> byFatProtein, List<GroupStats> bySize,
                               List<GroupStats> byEnergy, List<GroupStats> byGi, List<GroupStats> byPrebolus,
                               List<GroupStats> snacks, List<GroupStats> bySource,
                               List<HypoTreatment> hypoTreatments) {
    }

    /**
     * Food eaten during a low: a reading below {@value #HYPO_TREATMENT_BG} mg/dl from 30 min before to 10 min after
     * its start.
     *
     * @param lowestBg the lowest reading in that range
     * @param bgAfter1h glucose 1 h after the start (overtreatment shows as a high value)
     */
    public record HypoTreatment(String time, double carbs, List<String> foods, String source, int lowestBg,
                                Integer bgAfter1h) {
    }

    static final int HYPO_TREATMENT_BG = 70;
    static final long HYPO_TREATMENT_BEFORE = 30 * 60_000L;
    static final long HYPO_TREATMENT_AFTER = 10 * 60_000L;

    private MealImpactAnalyzer() {
    }

    public static MealAnalysis analyze(ReportData data, long from, long to) {
        List<MealOutcome> outcomes = outcomes(data, from, to);
        List<HypoTreatment> hypoTreatments = hypoTreatments(data, from, to);
        return new MealAnalysis(outcomes, foods(data, outcomes, from, to),
                                groups(outcomes, Map.of("1 śniadanie (5-11)", m -> m.window()
                                                                                    .equals("śniadanie"),
                                                        "2 obiad (11-16)", m -> m.window()
                                                                                 .equals("obiad"),
                                                        "3 kolacja (16-21)", m -> m.window()
                                                                                   .equals("kolacja"),
                                                        "4 późno (21-5)", m -> m.window()
                                                                                .equals("późno"))),
                                byHour(outcomes),
                                groups(outcomes, Map.of("1 poniżej 1 WBT", m -> m.wbt() < 1,
                                                        "2 WBT 1-2", m -> m.wbt() >= 1 && m.wbt() <= 2,
                                                        "3 WBT ponad 2", m -> m.wbt() > 2)),
                                groups(outcomes, Map.of("1 do 30 g", m -> m.carbs() < 30,
                                                        "2 30-60 g", m -> m.carbs() >= 30 && m.carbs() <= 60,
                                                        "3 ponad 60 g", m -> m.carbs() > 60)),
                                groups(outcomes, Map.of("1 do 400 kcal", m -> m.energy() != null && m.energy() < 400,
                                                        "2 400-800 kcal", m -> m.energy() != null
                                                                && m.energy() >= 400 && m.energy() <= 800,
                                                        "3 ponad 800 kcal", m -> m.energy() != null
                                                                && m.energy() > 800)),
                                groups(outcomes, Map.of("1 IG niski (<55)", m -> m.gi() != null && m.gi() < 55,
                                                        "2 IG średni (55-69)", m -> m.gi() != null && m.gi() >= 55
                                                                && m.gi() < 70,
                                                        "3 IG wysoki (70+)", m -> m.gi() != null && m.gi() >= 70)),
                                groups(outcomes, Map.of("1 bolus po jedzeniu", m -> m.prebolusMin() != null
                                                                && m.prebolusMin() < 0,
                                                        "2 bolus 0-10 min przed", m -> m.prebolusMin() != null
                                                                && m.prebolusMin() >= 0 && m.prebolusMin() <= 10,
                                                        "3 bolus 11-20 min przed", m -> m.prebolusMin() != null
                                                                && m.prebolusMin() > 10 && m.prebolusMin() <= 20,
                                                        "4 bolus ponad 20 min przed", m -> m.prebolusMin() != null
                                                                && m.prebolusMin() > 20,
                                                        "5 bez bolusa (tylko pętla)", m -> m.prebolusMin() == null)),
                                groups(outcomes, Map.of("1 podjadanie (<2 h po posiłku)", MealOutcome::snack,
                                                        "2 pozostałe", m -> !m.snack())),
                                groups(outcomes, Map.of("kalkulator", m -> m.source()
                                                                            .equals("kalkulator"),
                                                        "zdjęcie", m -> m.source()
                                                                         .equals("zdjęcie"),
                                                        "AAPS", m -> m.source()
                                                                      .equals("AAPS"))),
                                hypoTreatments);
    }

    /** A reading below {@link #HYPO_TREATMENT_BG} from 30 min before to 10 min after the meal start. */
    public static boolean isHypoTreatment(ReportData data, MealEpisode m) {
        return lowestAround(data, m) != null;
    }

    private static Integer lowestAround(ReportData data, MealEpisode m) {
        int[] values = data.glucose()
                           .values(m.start() - HYPO_TREATMENT_BEFORE, m.start() + HYPO_TREATMENT_AFTER);
        Integer lowest = null;
        for (int v : values) {
            if (v < HYPO_TREATMENT_BG && (lowest == null || v < lowest)) {
                lowest = v;
            }
        }
        return lowest;
    }

    static List<HypoTreatment> hypoTreatments(ReportData data, long from, long to) {
        List<HypoTreatment> result = new ArrayList<>();
        for (MealEpisode m : data.meals()) {
            if (m.start() < from || m.start() >= to) {
                continue;
            }
            Integer lowest = lowestAround(data, m);
            if (lowest != null) {
                result.add(new HypoTreatment(TIME.format(Instant.ofEpochMilli(m.start())
                                                                .atZone(data.zone())), logged(m),
                                             m.foods()
                                              .stream()
                                              .map(FoodPortion::name)
                                              .toList(), m.source(), lowest, data.glucose()
                                                                                 .near(m.start() + HOUR)));
            }
        }
        return result;
    }

    public static List<MealOutcome> outcomes(ReportData data, long from, long to) {
        List<MealEpisode> meals = data.meals();
        List<MealOutcome> result = new ArrayList<>();
        int blockStart = 0;
        while (blockStart < meals.size()) {
            int blockEnd = blockStart; // inclusive
            while (blockEnd + 1 < meals.size() && meals.get(blockEnd + 1)
                                                       .start() - meals.get(blockEnd)
                                                                       .start() < BLOCK_GAP) {
                blockEnd++;
            }
            List<MealEpisode> block = meals.subList(blockStart, blockEnd + 1);
            Double blockRatio = blockRatio(data, block);
            MealEpisode lead = block.stream()
                                    .max(Comparator.comparingDouble(MealImpactAnalyzer::logged))
                                    .orElseThrow();
            for (int i = blockStart; i <= blockEnd; i++) {
                MealEpisode m = meals.get(i);
                if (m.start() < from || m.start() >= to || isHypoTreatment(data, m)) {
                    continue; // a hypo treatment still counts in its block's carbs, but is not a meal outcome
                }
                long previous = i > 0 ? meals.get(i - 1)
                                             .start() : Long.MIN_VALUE;
                long next = i + 1 < meals.size() ? meals.get(i + 1)
                                                        .start() : Long.MAX_VALUE;
                Double effective = blockRatio == null ? null : blockRatio * logged(m);
                result.add(outcome(data, m, previous, next, block.size(), m == lead, effective, blockRatio));
            }
            blockStart = blockEnd + 1;
        }
        return result;
    }

    /**
     * Logged carbs that should act within 5 h: extended carbs only for the part of their duration inside the window
     * (they start {@code extendedDelayMinutes} after the meal).
     */
    static double logged(MealEpisode m) {
        if (m.extendedMinutes() <= 0) {
            return m.immediateCarbs() + m.extendedCarbs();
        }
        double inWindow = WINDOW / 60_000.0 - Math.max(0, m.extendedDelayMinutes());
        return m.immediateCarbs() + m.extendedCarbs() * Math.max(0, Math.min(1, inWindow / m.extendedMinutes()));
    }

    /**
     * Effective / logged carbs of a block of meals, from 30 min before its first meal to 5 h after its last one.
     * Blocks longer than {@link #MAX_BLOCK} are skipped (too much else happens).
     *
     * @return null without glucose at both ends, a profile or enough logged carbs
     */
    static Double blockRatio(ReportData data, List<MealEpisode> block) {
        long start = block.get(0)
                          .start();
        long end = block.get(block.size() - 1)
                        .start() + WINDOW;
        double logged = block.stream()
                             .mapToDouble(MealImpactAnalyzer::logged)
                             .sum();
        Integer startBg = data.glucose()
                              .near(start);
        Integer endBg = data.glucose()
                            .near(end);
        if (end - start > MAX_BLOCK || startBg == null || endBg == null || logged < 5 || !data.profiles()
                                                                                         .hasProfile()) {
            return null;
        }
        ProfileTimeline.Effective p = data.profiles()
                                          .at(start);
        double insulin = data.insulin()
                             .sum(start - 30 * 60_000L, end)
                             .aboveScheduled();
        double effective = insulin * p.carbRatio() + (endBg - startBg) * p.carbRatio() / p.sensitivity();
        return effective / logged;
    }

    static MealOutcome outcome(ReportData data, MealEpisode m, long previousStart, long nextStart, int blockMeals,
                               boolean blockLead, Double effective, Double ratio) {
        GlucoseSeries g = data.glucose();
        long s = m.start();
        Integer startBg = g.near(s);
        int[] early = g.values(s, s + 3 * HOUR);
        long[] earlyTimes = g.times(s, s + 3 * HOUR);
        Integer peakRise = null;
        Integer minutesToPeak = null;
        if (startBg != null && early.length > 0) {
            int peakIndex = 0;
            for (int k = 1; k < early.length; k++) {
                if (early[k] > early[peakIndex]) {
                    peakIndex = k;
                }
            }
            peakRise = early[peakIndex] - startBg;
            minutesToPeak = (int) ((earlyTimes[peakIndex] - s) / 60_000);
        }
        int[] all = g.values(s, s + WINDOW);
        Integer minBg = all.length == 0 ? null : java.util.Arrays.stream(all)
                                                                .min()
                                                                .getAsInt();
        Integer bg3h = g.near(s + 3 * HOUR);
        int[] late = g.values(s + 3 * HOUR, s + 6 * HOUR);
        Integer lateRise = bg3h == null || late.length == 0 ? null : java.util.Arrays.stream(late)
                                                                                    .max()
                                                                                    .getAsInt() - bg3h;
        boolean hypo = java.util.Arrays.stream(all)
                                       .anyMatch(v -> v < GlucoseMetricsCalculator.LOW);
        boolean hyper = java.util.Arrays.stream(all)
                                        .anyMatch(v -> v > GlucoseMetricsCalculator.VERY_HIGH);
        InsulinDelivery.Sum insulin = data.insulin()
                                          .sum(s - 30 * 60_000L, s + WINDOW);
        ZonedDateTime local = java.time.Instant.ofEpochMilli(s)
                                               .atZone(data.zone());
        boolean isolated = s - previousStart > 2 * HOUR && nextStart - s > 4 * HOUR;
        boolean snack = s - previousStart < 2 * HOUR;
        // the loop run just before the meal's own carbs were entered
        pl.diabetes.calculator.report.data.LoopState loop = data.loopAt(s - 60_000L);
        if (loop != null && loop.time() > s) {
            loop = null; // a later run may already count this meal's carbs
        }
        return new MealOutcome(s, TIME.format(local), window(local.getHour()), Stats.r1(m.immediateCarbs()),
                               Stats.r1(m.extendedCarbs()), m.foodLabels(), m.source(), Stats.r1(m.energy()),
                               weightedGi(m), startBg, peakRise, minutesToPeak, minBg, g.near(s + 4 * HOUR), lateRise,
                               hypo, hyper, Stats.r2(insulin.bolus), Stats.r2(insulin.loopExtra()),
                               prebolus(data.treatments(), s), isolated, snack, blockMeals, blockLead,
                               Stats.r1(effective), Stats.r2(ratio), loop == null ? null : Stats.r2(loop.iob()),
                               loop == null ? null : Stats.r1(loop.cob()), Stats.r1(m.wbt()), low6h(g, s) != null,
                               cobAtLow(data, low6h(g, s)), maxCob(data, s, s + 6 * HOUR));
    }

    /** Time of the first reading below 70 in 0-6 h after the meal, null without one. */
    static Long low6h(GlucoseSeries g, long start) {
        int[] values = g.values(start, start + 6 * HOUR);
        long[] times = g.times(start, start + 6 * HOUR);
        for (int k = 0; k < values.length; k++) {
            if (values[k] < GlucoseMetricsCalculator.LOW) {
                return times[k];
            }
        }
        return null;
    }

    private static Double cobAtLow(ReportData data, Long low) {
        if (low == null) {
            return null;
        }
        pl.diabetes.calculator.report.data.LoopState loop = data.loopAt(low);
        return loop == null || loop.cob() == null ? null : Stats.r1(loop.cob());
    }

    private static Double maxCob(ReportData data, long from, long to) {
        return data.loopBetween(from, to)
                   .stream()
                   .map(pl.diabetes.calculator.report.data.LoopState::cob)
                   .filter(java.util.Objects::nonNull)
                   .max(Double::compare)
                   .map(Stats::r1)
                   .orElse(null);
    }

    public static String window(int hour) {
        if (hour >= 5 && hour < 11) {
            return "śniadanie";
        }
        if (hour >= 11 && hour < 16) {
            return "obiad";
        }
        return hour >= 16 && hour < 21 ? "kolacja" : "późno";
    }

    /** Minutes from the first manual bolus within 45 min before to 30 min after the meal; null without a bolus. */
    static Integer prebolus(List<Treatment> treatments, long start) {
        return treatments.stream()
                         .filter(t -> t.valid() && t.getDate() != null && t.getInsulin() != null
                                 && t.getInsulin() > 0 && !t.isSmb() && t.getDate() >= start - 45 * 60_000L
                                 && t.getDate() <= start + 30 * 60_000L)
                         .map(Treatment::getDate)
                         .min(Long::compare)
                         .map(d -> (int) ((start - d) / 60_000))
                         .orElse(null);
    }

    private static Integer weightedGi(MealEpisode m) {
        double sum = 0;
        double weight = 0;
        for (FoodPortion f : m.foods()) {
            if (f.gi() != null && f.gi() > 0 && f.carbs() != null && f.carbs() > 0) {
                sum += f.gi() * f.carbs();
                weight += f.carbs();
            }
        }
        return weight == 0 ? null : (int) Math.round(sum / weight);
    }

    private static List<GroupStats> groups(List<MealOutcome> outcomes, Map<String, Predicate<MealOutcome>> groups) {
        return groups.entrySet()
                     .stream()
                     .sorted(Map.Entry.comparingByKey())
                     .map(e -> stats(e.getKey()
                                      .replaceFirst("^\\d ", ""), outcomes.stream()
                                                                         .filter(e.getValue())
                                                                         .toList()))
                     .filter(s -> s.meals() > 0)
                     .toList();
    }

    private static List<GroupStats> byHour(List<MealOutcome> outcomes) {
        List<GroupStats> result = new ArrayList<>();
        for (int h = 0; h < 24; h += 2) {
            int hour = h;
            List<MealOutcome> in = outcomes.stream()
                                           .filter(m -> {
                                               int mh = Integer.parseInt(m.time()
                                                                          .substring(11, 13));
                                               return mh >= hour && mh < hour + 2;
                                           })
                                           .toList();
            if (!in.isEmpty()) {
                result.add(stats("%02d-%02d".formatted(h, h + 2), in));
            }
        }
        return result;
    }

    static GroupStats stats(String name, List<MealOutcome> meals) {
        return new GroupStats(name, meals.size(), Stats.r1(Stats.median(meals.stream()
                                                                             .map(m -> m.peakRise() == null ? null
                                                                                     : m.peakRise()
                                                                                        .doubleValue())
                                                                             .toList())),
                              Stats.r1(Stats.median(meals.stream()
                                                         .map(m -> m.lateRise() == null ? null : m.lateRise()
                                                                                                  .doubleValue())
                                                         .toList())),
                              Stats.r2(Stats.median(meals.stream()
                                                         .map(MealOutcome::carbRatio)
                                                         .toList())),
                              pct(meals, MealOutcome::hyper), pct(meals, MealOutcome::hypo));
    }

    private static Double pct(List<MealOutcome> meals, Predicate<MealOutcome> p) {
        return meals.isEmpty() ? null : Stats.r1(meals.stream()
                                                      .filter(p)
                                                      .count() * 100.0 / meals.size());
    }

    /** Foods eaten in at least {@link #MIN_FOOD_MEALS} meals, the most suspicious first. */
    static List<FoodImpact> foods(ReportData data, List<MealOutcome> outcomes, long from, long to) {
        Map<Long, MealOutcome> byStart = new LinkedHashMap<>();
        outcomes.forEach(o -> byStart.put(o.startMillis(), o));
        Map<String, List<Object[]>> byFood = new LinkedHashMap<>(); // {outcome, share, alone, name}
        for (MealEpisode m : data.meals()) {
            MealOutcome o = byStart.get(m.start());
            if (o == null || m.foods()
                              .isEmpty()) {
                continue;
            }
            double total = m.foods()
                            .stream()
                            .mapToDouble(f -> f.carbs() == null ? 0 : f.carbs())
                            .sum();
            for (FoodPortion f : m.foods()) {
                double share = total > 0 && f.carbs() != null ? f.carbs() / total : 1.0 / m.foods()
                                                                                          .size();
                byFood.computeIfAbsent(f.key(), k -> new ArrayList<>())
                      .add(new Object[]{o, share, m.foods()
                                                   .size() == 1, f.name()});
            }
        }
        List<FoodImpact> result = new ArrayList<>();
        byFood.forEach((key, rows) -> {
            if (rows.size() < MIN_FOOD_MEALS) {
                return;
            }
            List<MealOutcome> meals = rows.stream()
                                          .map(r -> (MealOutcome) r[0])
                                          .toList();
            List<MealOutcome> alone = rows.stream()
                                          .filter(r -> (Boolean) r[2])
                                          .map(r -> (MealOutcome) r[0])
                                          .toList();
            Double ratio = Stats.median(meals.stream()
                                             .filter(o -> o.blockMeals() <= MAX_FOOD_BLOCK)
                                             .map(MealOutcome::carbRatio)
                                             .toList());
            Double ratioAlone = Stats.median(alone.stream()
                                                  .filter(o -> o.blockMeals() <= MAX_FOOD_BLOCK)
                                                  .map(MealOutcome::carbRatio)
                                                  .toList());
            GroupStats st = stats(key, meals);
            Double share = Stats.mean(rows.stream()
                                          .map(r -> (Double) r[1])
                                          .toList());
            result.add(new FoodImpact((String) rows.get(rows.size() - 1)[3], meals.size(), alone.size(),
                                      Stats.r2(ratio), Stats.r2(ratioAlone), st.medianPeakRise(),
                                      st.medianLateRise(), st.hyperPct(), st.hypoPct(), Stats.r2(share),
                                      verdict(ratioAlone != null && alone.size() >= MIN_FOOD_MEALS ? ratioAlone
                                              : ratio, st)));
        });
        result.sort(Comparator.comparingDouble((FoodImpact f) -> -suspicion(f)));
        return result;
    }

    private static double suspicion(FoodImpact f) {
        double r = f.medianCarbRatio() == null ? 1 : f.medianCarbRatio();
        return Math.abs(Math.log(Math.max(0.1, r))) + (f.hyperPct() == null ? 0 : f.hyperPct() / 100)
                + (f.hypoPct() == null ? 0 : f.hypoPct() / 50);
    }

    static String verdict(Double ratio, GroupStats st) {
        if (ratio == null) {
            return st.hypoPct() != null && st.hypoPct() >= 30 ? "częste hipo po posiłku"
                    : st.hyperPct() != null && st.hyperPct() >= 30 ? "częste hiper po posiłku" : "za mało danych";
        }
        if (ratio > RATIO_HIGH) {
            return "prawdopodobnie ~%d%% więcej węglowodanów niż zalogowano (albo duży wpływ tłuszczu/białka)".formatted(
                    Math.round((ratio - 1) * 100));
        }
        if (ratio < RATIO_LOW) {
            return "prawdopodobnie ~%d%% mniej węglowodanów niż zalogowano (ryzyko hipo)".formatted(
                    Math.round((1 - ratio) * 100));
        }
        return "zgodne z zalogowanymi węglowodanami";
    }
}
