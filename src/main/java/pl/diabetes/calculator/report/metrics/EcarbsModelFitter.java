package pl.diabetes.calculator.report.metrics;

import pl.diabetes.calculator.config.WbtEcarbsProperties;
import pl.diabetes.calculator.report.data.MealEpisode;
import pl.diabetes.calculator.report.data.ProfileTimeline;
import pl.diabetes.calculator.report.data.ReportData;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;

/**
 * Fits the meal-dependent eCarbs factor ({@link WbtEcarbsProperties#factorFor}) to what the meals of the last 28 days
 * needed (docs §8.12, AD-15).
 * <p>
 * Meals are usually 1-5 h apart, so the unit is a <b>block</b>: meals less than 4 h apart, as for the effective carbs
 * of {@link MealImpactAnalyzer}, with at most 12 h from the first to the last meal. Its window runs from 30 min before
 * the first meal to 6 h after the last one, or to the next block if that starts sooner.
 * <p>
 * <b>Observed factor</b> of a block with at least {@code min-wbt} WBT: the carbs that explain its insulin and glucose
 * change (Autotune-like: insulin above the planned basal × IC + ΔBG × IC / ISF), minus its carbs, per gram of WBT:
 * {@code (effective − carbs × r) / (WBT × 10)}. {@code r} is the median effective / logged ratio of blocks without WBT,
 * so an IC error is not taken for a fat/protein effect. This does not depend on what was sent to AAPS: if too much was
 * sent, the loop gave too much insulin and glucose fell, which lowers the result.
 * <p>
 * <b>Fit</b>: {@code observed = factor + perWbt × (WBT − 2) + lowCarb × lowCarbShare(carbs)}, for a block the
 * WBT-weighted mean of its meals' terms, by least squares with Huber weights (a few odd blocks do not decide). The
 * current values count as {@value #PRIOR_MEALS} blocks that behave exactly as the current model, so few blocks move
 * the fit only a little. Each suggestion is limited per week.
 */
public final class EcarbsModelFitter {

    static final long HOUR = 3_600_000L;
    /** Effective carbs are counted up to 6 h after the block's last meal (eCarbs start at +60 min, last up to 6 h). */
    static final long WINDOW = 6 * HOUR;
    /** The window ends at the next block's start, but not sooner than this after the block's last meal. */
    static final long MIN_TAIL = 4 * HOUR;
    /** Longer blocks (a day of grazing) are skipped: too much else happens. */
    static final long MAX_SPAN = 12 * HOUR;
    /** Carbs without composition (hypo treatment, AAPS entries) allowed in a block; they count as carbs without WBT. */
    static final double MAX_UNKNOWN_CARBS = 20;
    static final long DAYS = 28;
    static final double PRIOR_MEALS = 10;
    /** Blocks with WBT before any suggestion; from {@link #HIGH_MEALS} the confidence is high. */
    static final int MIN_MEALS = 12;
    static final int HIGH_MEALS = 25;
    /** Blocks without WBT needed for the IC correction {@code r}; with fewer it is 1. */
    static final int MIN_CARB_ONLY = 5;
    static final double CARB_ONLY_MAX_WBT = 0.5;
    static final double CARB_ONLY_MIN_CARBS = 10;
    private static final double HUBER_K = 1.345;

    static final Spec FACTOR = new Spec("wbt-ecarbs.factor", 0.05, 0.1, Double.NaN, Double.NaN);
    static final Spec PER_WBT = new Spec("wbt-ecarbs.per-wbt", 0.02, 0.025, -0.05, 0.15);
    static final Spec LOW_CARB = new Spec("wbt-ecarbs.low-carb", 0.05, 0.05, 0, 0.3);
    static final String MAX_FACTOR = "wbt-ecarbs.max-factor";

    private EcarbsModelFitter() {
    }

    /**
     * @param deadband smaller differences give no suggestion
     * @param maxStep  largest change in one week
     */
    record Spec(String key, double deadband, double maxStep, double min, double max) {
    }

    /**
     * One block with WBT: what it needed per gram of WBT.
     *
     * @param wbt      WBT of the block
     * @param carbs    carbs of the block, g
     * @param x        the model terms {1, WBT − 2, lowCarbShare}, WBT-weighted mean over the block's meals
     * @param observed carbs needed beyond the block's carbs per gram of WBT
     * @param model    the current model's factor (WBT-weighted mean over the block's meals, with the limits)
     */
    public record Sample(long startMillis, int meals, double wbt, double carbs, double[] x, double observed,
                         double model) {

        /** A block of one meal. */
        static Sample single(long startMillis, double wbt, double carbs, double observed, WbtEcarbsProperties rules) {
            return new Sample(startMillis, 1, wbt, carbs, row(wbt, carbs, rules), observed,
                              rules.factorFor(wbt, carbs));
        }
    }

    /**
     * @param fitted    the fitted value, null when the fit failed
     * @param suggested the value to set, null for no change
     * @param direction "zwiększyć", "zmniejszyć" or "bez zmian"
     */
    public record Param(String key, double current, Double fitted, Double suggested, String direction) {
    }

    /** Observed vs current model factor (medians) in a WBT or carbs band, to see whether the shape fits. */
    public record Band(String group, int meals, Double medianObserved, Double medianModel) {
    }

    /**
     * @param meals         blocks with WBT in the 28 days
     * @param carbOnlyMeals blocks without WBT for the IC correction
     * @param carbOnlyRatio their median effective / logged carbs ({@code r}), 1 with too few of them
     * @param confidence    "za mało danych", "średnia" or "wysoka"
     * @param hypoOverride  hypos with high COB: only decreases are suggested
     */
    public record Fit(int meals, int minMeals, int carbOnlyMeals, double carbOnlyRatio, String confidence,
                      boolean hypoOverride, List<Param> params, List<Band> bands, String note) {

        /** The suggested changes as application.yml keys ("wbt-ecarbs.factor: 0.5 → 0.6"), empty for none. */
        public List<String> suggestions() {
            return params.stream()
                         .filter(p -> p.suggested() != null)
                         .map(p -> "%s: %s → %s".formatted(p.key(), format(p.current()), format(p.suggested())))
                         .toList();
        }
    }

    /** A block with its effective carbs. */
    private record Block(long start, List<MealEpisode> meals, double carbs, double wbt, double effective) {
    }

    public static Fit analyze(ReportData data, WbtEcarbsProperties rules, boolean hypoOverride) {
        long to = data.endMillis();
        long from = Math.max(to - DAYS * ReportData.DAY, data.dataStartMillis());
        List<Block> carbOnly = new ArrayList<>();
        List<Block> withWbt = new ArrayList<>();
        List<MealEpisode> meals = data.meals();
        int first = 0;
        while (first < meals.size()) {
            int last = first; // inclusive
            while (last + 1 < meals.size() && meals.get(last + 1)
                                                   .start() - meals.get(last)
                                                                   .start() < MealImpactAnalyzer.BLOCK_GAP) {
                last++;
            }
            List<MealEpisode> block = meals.subList(first, last + 1);
            long next = last + 1 < meals.size() ? meals.get(last + 1)
                                                       .start() : Long.MAX_VALUE;
            first = last + 1;
            long start = block.get(0)
                              .start();
            long lastStart = block.get(block.size() - 1)
                                  .start();
            long end = Math.min(lastStart + WINDOW, next);
            double unknown = block.stream()
                                  .mapToDouble(MealEpisode::unknownCarbs)
                                  .sum();
            if (start < from || end > to || lastStart - start > MAX_SPAN || end - lastStart < MIN_TAIL
                    || unknown > MAX_UNKNOWN_CARBS || block.stream()
                                                           .anyMatch(m -> MealImpactAnalyzer.isHypoTreatment(data, m))) {
                continue; // a hypo treatment's carbs only lift a low: the block says nothing about WBT
            }
            Double effective = effectiveCarbs(data, start, end);
            if (effective == null) {
                continue;
            }
            double carbs = block.stream()
                                .mapToDouble(MealEpisode::immediateCarbs)
                                .sum();
            double wbt = block.stream()
                              .mapToDouble(MealEpisode::wbt)
                              .sum();
            Block b = new Block(start, List.copyOf(block), carbs, wbt, effective);
            if (wbt < CARB_ONLY_MAX_WBT && carbs >= CARB_ONLY_MIN_CARBS) {
                carbOnly.add(b);
            } else if (wbt >= Math.max(rules.getMinWbt(), CARB_ONLY_MAX_WBT)) {
                withWbt.add(b);
            }
        }
        double r = carbOnly.size() >= MIN_CARB_ONLY ? Stats.median(carbOnly.stream()
                                                                            .map(b -> b.effective() / b.carbs())
                                                                            .toList()) : 1.0;
        List<Sample> samples = withWbt.stream()
                                      .map(b -> sample(b, r, rules))
                                      .toList();
        return fit(samples, carbOnly.size(), r, rules, hypoOverride);
    }

    private static Sample sample(Block b, double r, WbtEcarbsProperties rules) {
        double[] x = new double[3];
        double model = 0;
        for (MealEpisode m : b.meals()) {
            double weight = m.wbt() / b.wbt();
            double[] row = row(m.wbt(), m.immediateCarbs(), rules);
            for (int k = 0; k < 3; k++) {
                x[k] += weight * row[k];
            }
            model += weight * rules.factorFor(m.wbt(), m.immediateCarbs());
        }
        double observed = clamp((b.effective() - b.carbs() * r) / (b.wbt() * 10), -1, 2);
        return new Sample(b.start(), b.meals()
                                      .size(), b.wbt(), b.carbs(), x, observed, model);
    }

    /**
     * Carbs that explain the insulin and glucose change from 30 min before {@code start} to {@code end}, null without
     * glucose at both ends or a profile.
     */
    static Double effectiveCarbs(ReportData data, long start, long end) {
        Integer startBg = data.glucose()
                              .near(start);
        Integer endBg = data.glucose()
                            .near(end);
        if (startBg == null || endBg == null || !data.profiles()
                                                     .hasProfile()) {
            return null;
        }
        ProfileTimeline.Effective p = data.profiles()
                                          .at(start);
        double insulin = data.insulin()
                             .sum(start - 30 * 60_000L, end)
                             .aboveScheduled();
        return insulin * p.carbRatio() + (endBg - startBg) * p.carbRatio() / p.sensitivity();
    }

    static Fit fit(List<Sample> samples, int carbOnlyMeals, double r, WbtEcarbsProperties rules,
                   boolean hypoOverride) {
        int n = samples.size();
        String confidence = n < MIN_MEALS ? "za mało danych" : n < HIGH_MEALS ? "średnia" : "wysoka";
        double[] current = {rules.getFactor(), rules.getPerWbt(), rules.getLowCarb()};
        double[] fitted = n == 0 ? null : solve(samples, current, rules);
        List<Param> params = new ArrayList<>();
        Spec[] specs = {FACTOR, PER_WBT, LOW_CARB};
        for (int k = 0; k < specs.length; k++) {
            Spec spec = specs[k];
            double min = Double.isNaN(spec.min()) ? rules.getMinFactor() : spec.min();
            double max = Double.isNaN(spec.max()) ? rules.getMaxFactor() : spec.max();
            Double value = fitted == null ? null : round(fitted[k], 3);
            Double suggested = null;
            if (value != null && n >= MIN_MEALS && Math.abs(value - current[k]) >= spec.deadband()) {
                double step = clamp(value - current[k], -spec.maxStep(), spec.maxStep());
                suggested = round(clamp(current[k] + step, min, max), 3);
            }
            if (hypoOverride && k == 0) {
                suggested = round(Math.max(rules.getMinFactor(), current[k] - FACTOR.maxStep()), 3);
            } else if (hypoOverride && suggested != null && suggested >= current[k]) {
                suggested = null; // only decreases after hypos with high COB
            }
            if (suggested != null && Math.abs(suggested - current[k]) < 1e-9) {
                suggested = null;
            }
            params.add(new Param(spec.key(), current[k], value, suggested, direction(current[k], suggested)));
        }
        Double maxSuggested = hypoOverride && rules.getMaxFactor() - 0.1 >= rules.getMinFactor()
                ? round(rules.getMaxFactor() - 0.1, 3) : null;
        params.add(new Param(MAX_FACTOR, rules.getMaxFactor(), null, maxSuggested,
                             direction(rules.getMaxFactor(), maxSuggested)));
        List<Band> bands = new ArrayList<>();
        band(bands, "1-2 WBT", samples, s -> s.wbt() <= 2, rules);
        band(bands, "2-4 WBT", samples, s -> s.wbt() > 2 && s.wbt() <= 4, rules);
        band(bands, "ponad 4 WBT", samples, s -> s.wbt() > 4, rules);
        band(bands, "węglowodany < 15 g", samples, s -> s.carbs() < 15, rules);
        band(bands, "węglowodany 15-40 g", samples, s -> s.carbs() >= 15 && s.carbs() <= 40, rules);
        band(bands, "węglowodany > 40 g", samples, s -> s.carbs() > 40, rules);
        String note = ("%d bloków posiłków z WBT w %d dniach (posiłki < 4 h od siebie, do 12 h od pierwszego do "
                       + "ostatniego, okno do 6 h po ostatnim); korekta IC r = %s z %d bloków bez WBT%s; wartości obecne liczą się jak %d bloków")
                .formatted(n, DAYS, format(round(r, 2)), carbOnlyMeals,
                           carbOnlyMeals < MIN_CARB_ONLY ? " (za mało, przyjęto 1)" : "", (int) PRIOR_MEALS)
                + (hypoOverride ? "; hipo przy wysokim COB: tylko zmniejszenia" : "");
        return new Fit(n, MIN_MEALS, carbOnlyMeals, round(r, 2), confidence, hypoOverride, params, bands, note);
    }

    /**
     * Weighted least squares of observed = b + s·(WBT − 2) + l·lowCarbShare with Huber weights on the meals and
     * {@link #PRIOR_MEALS} pseudo-meals on the current model (at 1, 2 and 4 WBT with enough carbs and at 2 WBT without
     * carbs, so the prior pins all three parameters).
     */
    static double[] solve(List<Sample> samples, double[] current, WbtEcarbsProperties rules) {
        List<double[]> prior = new ArrayList<>();
        for (double[] point : new double[][]{{1, rules.getCarbRef()}, {2, rules.getCarbRef()}, {4, rules.getCarbRef()},
                                             {2, 0}}) {
            double[] x = row(point[0], point[1], rules);
            prior.add(new double[]{x[0], x[1], x[2], dot(x, current)});
        }
        double priorWeight = PRIOR_MEALS / prior.size();
        double[] beta = current.clone();
        double[] weights = new double[samples.size()];
        Arrays.fill(weights, 1);
        for (int iteration = 0; iteration < 20; iteration++) {
            double[][] a = new double[3][3];
            double[] b = new double[3];
            for (double[] p : prior) {
                accumulate(a, b, new double[]{p[0], p[1], p[2]}, p[3], priorWeight);
            }
            for (int i = 0; i < samples.size(); i++) {
                Sample s = samples.get(i);
                accumulate(a, b, s.x(), s.observed(), weights[i]);
            }
            double[] next = gauss(a, b);
            if (next == null) {
                return null;
            }
            double[] residuals = new double[samples.size()];
            for (int i = 0; i < samples.size(); i++) {
                Sample s = samples.get(i);
                residuals[i] = s.observed() - dot(s.x(), next);
            }
            double scale = Math.max(0.05, 1.4826 * Stats.median(Arrays.stream(residuals)
                                                                      .map(Math::abs)
                                                                      .boxed()
                                                                      .toList()));
            for (int i = 0; i < samples.size(); i++) {
                double limit = HUBER_K * scale;
                weights[i] = Math.abs(residuals[i]) <= limit ? 1 : limit / Math.abs(residuals[i]);
            }
            boolean converged = Math.abs(next[0] - beta[0]) + Math.abs(next[1] - beta[1])
                                + Math.abs(next[2] - beta[2]) < 1e-6;
            beta = next;
            if (converged) {
                break;
            }
        }
        return beta;
    }

    private static double[] row(double wbt, double carbs, WbtEcarbsProperties rules) {
        return new double[]{1, wbt - WbtEcarbsProperties.PIVOT_WBT, rules.lowCarbShare(carbs)};
    }

    private static double dot(double[] x, double[] beta) {
        return x[0] * beta[0] + x[1] * beta[1] + x[2] * beta[2];
    }

    private static void accumulate(double[][] a, double[] b, double[] x, double y, double w) {
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                a[i][j] += w * x[i] * x[j];
            }
            b[i] += w * x[i] * y;
        }
    }

    /** Solves a·x = b (3×3) with partial pivoting, null when singular. */
    static double[] gauss(double[][] a, double[] b) {
        int n = b.length;
        double[][] m = new double[n][n + 1];
        for (int i = 0; i < n; i++) {
            System.arraycopy(a[i], 0, m[i], 0, n);
            m[i][n] = b[i];
        }
        for (int col = 0; col < n; col++) {
            int pivot = col;
            for (int row = col + 1; row < n; row++) {
                if (Math.abs(m[row][col]) > Math.abs(m[pivot][col])) {
                    pivot = row;
                }
            }
            if (Math.abs(m[pivot][col]) < 1e-12) {
                return null;
            }
            double[] tmp = m[col];
            m[col] = m[pivot];
            m[pivot] = tmp;
            for (int row = 0; row < n; row++) {
                if (row != col) {
                    double f = m[row][col] / m[col][col];
                    for (int k = col; k <= n; k++) {
                        m[row][k] -= f * m[col][k];
                    }
                }
            }
        }
        double[] x = new double[n];
        for (int i = 0; i < n; i++) {
            x[i] = m[i][n] / m[i][i];
        }
        return x;
    }

    private static void band(List<Band> bands, String group, List<Sample> samples, Predicate<Sample> filter,
                             WbtEcarbsProperties rules) {
        List<Sample> in = samples.stream()
                                 .filter(filter)
                                 .toList();
        if (in.isEmpty()) {
            return;
        }
        bands.add(new Band(group, in.size(), Stats.r2(Stats.median(in.stream()
                                                                    .map(Sample::observed)
                                                                    .toList())),
                           Stats.r2(Stats.median(in.stream()
                                                   .map(Sample::model)
                                                   .toList()))));
    }

    private static String direction(double current, Double suggested) {
        return suggested == null ? "bez zmian" : suggested > current ? "zwiększyć" : "zmniejszyć";
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double round(double value, int places) {
        double scale = Math.pow(10, places);
        return Math.round(value * scale) / scale;
    }

    public static String format(double value) {
        return String.valueOf(round(value, 3));
    }
}
