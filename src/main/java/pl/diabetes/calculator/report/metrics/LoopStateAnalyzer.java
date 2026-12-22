package pl.diabetes.calculator.report.metrics;

import pl.diabetes.calculator.report.data.LoopState;
import pl.diabetes.calculator.report.data.ProfileTimeline;
import pl.diabetes.calculator.report.data.ReportData;
import pl.diabetes.calculator.report.metrics.SettingsSignalsCalculator.Signal;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What AndroidAPS did with sensitivity: the autosens ratio and the ISF the loop really used (Dynamic ISF or
 * autosens-adjusted) compared with the profile ISF at the same moment. A ratio that stays away from 1 for weeks means
 * the loop keeps correcting the profile, so the profile (basal, ISF) probably does not fit:
 * <ul>
 *     <li>autosens median &ge; {@link #HIGH} over at least {@link #MIN_DAYS} days: resistance, the profile is too weak;
 *     &le; {@link #LOW}: the profile is too strong</li>
 *     <li>used ISF / profile ISF median &lt; 0.85: the loop treats glucose with stronger insulin than the profile says
 *     (profile ISF too high, or the Dynamic ISF factor too aggressive); &gt; 1.15 the opposite</li>
 * </ul>
 * Changes stay at most 20% and are hints, as in {@link SettingsSignalsCalculator}.
 * <p>
 * Insulin and carbs on board, insulin activity, deviation and the loop status are aggregated the same way (period,
 * clock hour, last days). Basal hints from the loop use only "fasting" runs ({@link LoopState#fasting()}: no COB,
 * under 0.5 U of bolus insulin): basal IOB below zero in most of them means the loop keeps cutting the basal (basal too
 * high); a deviation that stays positive (negative) means glucose rises (falls) without food or bolus (basal too weak
 * or too strong, or unlogged food). Status-only documents ({@link LoopState#isLoopRun()} false) count only for the
 * loop status.
 */
public final class LoopStateAnalyzer {

    static final double HIGH = 1.1;
    static final double LOW = 0.9;
    static final int MIN_DAYS = 7;
    static final int DAYS_SHOWN = 14;
    /**
     * Loop runs in a one-hour block before its median is shown (one run every 5 minutes = 12 per hour and day, so
     * about 2 days). Hours match the one-hour profile segments AAPS lets the user set.
     */
    static final int MIN_BLOCK_SAMPLES = 24;

    /** Share of fasting runs that makes an hour's basal hint. */
    static final double HINT_SHARE = 60;
    /** Fasting runs in an hour before it may give a basal hint (one full fasting hour on 3 days). */
    static final int MIN_HINT_SAMPLES = 36;
    /** Days with less of the closed loop are marked (their numbers say less about the settings). */
    static final double LOW_LOOP_PCT = 90;

    /**
     * One clock hour over the whole period.
     *
     * @param iob                      median IOB, U
     * @param activityPerHour          median insulin activity, U/h
     * @param cob                      median COB of the runs with carbs on board, g
     * @param pctCob                   % of runs with COB &gt; 0
     * @param deviation                median deviation of all runs, mg/dl per 5 min
     * @param fastingSamples           runs without COB and with &lt; 0.5 U bolus insulin
     * @param basalIobFasting          median basal IOB of the fasting runs, U
     * @param pctBasalIobNegative      % of fasting runs with basal IOB &lt; 0
     * @param deviationFasting         median deviation of the fasting runs
     * @param pctDeviationPositive     % of fasting runs with deviation &gt; 0
     */
    public record LoopBlock(String period, int samples, Double sensitivityRatio, Double isfToProfile, Double iob,
                            Double activityPerHour, Double cob, Double pctCob, Double deviation, int fastingSamples,
                            Double basalIobFasting, Double pctBasalIobNegative, Double deviationFasting,
                            Double pctDeviationPositive) {
    }

    /**
     * @param deviationPlus  sum of positive deviations of the day, mg/dl (rises insulin does not explain)
     * @param deviationMinus sum of negative deviations, mg/dl
     * @param pctClosedLoop  % of status documents with the closed loop; null without statuses
     * @param otherStatuses  % of the other statuses (loop suspended, pump disconnected, ...)
     * @param lowLoop        closed loop under {@link #LOW_LOOP_PCT}% of the day: less reliable for settings
     */
    public record LoopDay(String date, int samples, Double sensitivityRatio, Double minRatio, Double maxRatio,
                          Double isfToProfile, Double iob, Double iobMax, Double basalIob, Double pctBasalIobNegative,
                          Double pctCob, Double deviationPlus, Double deviationMinus, Double pctClosedLoop,
                          Map<String, Double> otherStatuses, boolean lowLoop) {
    }

    /**
     * Insulin, carbs and loop status of the whole period.
     *
     * @param iob                  median IOB, U (P10-P90 in iobP10/iobP90)
     * @param basalIob             median basal IOB, U
     * @param pctBasalIobNegative  % of runs with basal IOB &lt; 0 (loop below the profile basal)
     * @param activityPerHour      median insulin activity, U/h
     * @param cob                  median COB of the runs with carbs on board, g
     * @param pctCob               % of runs with COB &gt; 0
     * @param deviation            median deviation of all runs, mg/dl per 5 min
     * @param deviationFasting     median deviation of the fasting runs
     * @param pctDeviationPositive % of fasting runs with deviation &gt; 0
     * @param pctClosedLoop        % of status documents with the closed loop
     * @param statuses             % of every status
     */
    public record LoopInsulin(Double iob, Double iobP10, Double iobP90, Double basalIob, Double pctBasalIobNegative,
                              Double activityPerHour, Double cob, Double pctCob, Double deviation,
                              Double deviationFasting, Double pctDeviationPositive, Double pctClosedLoop,
                              Map<String, Double> statuses) {
    }

    /**
     * @param sensitivityRatio median autosens ratio of the whole period
     * @param pctResistant     % of loop runs with ratio &ge; {@link #HIGH}
     * @param pctSensitive     % of loop runs with ratio &le; {@link #LOW}
     * @param isfToProfile     median used ISF / profile ISF; with Dynamic ISF on, only from runs since it was
     *                         switched on (older runs used another ISF logic)
     * @param dynamicIsf       true when the newest loop run sent {@code variable_sens} (Dynamic ISF on now)
     * @param dynamicIsfSince  first day of the current unbroken stretch of runs with Dynamic ISF, null when off
     */
    public record LoopAnalysis(int samples, int days, String error, boolean dynamicIsf, String dynamicIsfSince,
                               Double sensitivityRatio,
                               Double ratioP10, Double ratioP90, Double pctResistant, Double pctSensitive,
                               Double isfToProfile, LoopInsulin insulin, List<LoopBlock> blocks,
                               List<LoopDay> lastDays, List<Signal> signals) {
    }

    private LoopStateAnalyzer() {
    }

    public static LoopAnalysis analyze(ReportData data) {
        List<LoopState> all = data.loopStates();
        List<LoopState> states = all.stream()
                                    .filter(LoopState::isLoopRun)
                                    .toList();
        if (states.isEmpty()) {
            return new LoopAnalysis(0, 0, data.loopError(), false, null, null, null, null, null, null, null, null,
                                    List.of(), List.of(), List.of());
        }
        ProfileTimeline profiles = data.profiles();
        boolean dynamicIsf = states.get(states.size() - 1)
                                   .variableSens() != null;
        long dynamicFrom = Long.MIN_VALUE;
        if (dynamicIsf) {
            int i = states.size() - 1;
            while (i > 0 && states.get(i - 1)
                                  .variableSens() != null) {
                i--;
            }
            dynamicFrom = states.get(i)
                                .time();
        }
        List<Double> ratios = new ArrayList<>();
        List<Double> isfRatios = new ArrayList<>();
        java.util.Set<LocalDate> isfDays = new java.util.HashSet<>();
        Map<LocalDate, List<double[]>> byDay = new LinkedHashMap<>();
        Map<LocalDate, List<LoopState>> runsByDay = new LinkedHashMap<>();
        Map<LocalDate, List<String>> statusByDay = new LinkedHashMap<>();
        List<List<Double>> blockRatios = new ArrayList<>();
        List<List<Double>> blockIsf = new ArrayList<>();
        List<List<LoopState>> blockRuns = new ArrayList<>();
        for (int b = 0; b < 24; b++) {
            blockRatios.add(new ArrayList<>());
            blockIsf.add(new ArrayList<>());
            blockRuns.add(new ArrayList<>());
        }
        List<String> statuses = new ArrayList<>();
        for (LoopState s : all) {
            if (s.pumpStatus() != null) {
                statuses.add(s.pumpStatus());
                statusByDay.computeIfAbsent(data.localDate(s.time()), d -> new ArrayList<>())
                           .add(s.pumpStatus());
            }
        }
        for (LoopState s : states) {
            Double isfToProfile = null;
            if (s.isf() != null && profiles.hasProfile()) {
                double profileIsf = profiles.at(s.time())
                                            .sensitivity();
                if (profileIsf > 0) {
                    isfToProfile = s.isf() / profileIsf;
                }
            }
            int block = Instant.ofEpochMilli(s.time())
                               .atZone(data.zone())
                               .getHour();
            blockRuns.get(block)
                     .add(s);
            runsByDay.computeIfAbsent(data.localDate(s.time()), d -> new ArrayList<>())
                     .add(s);
            if (s.sensitivityRatio() != null) {
                ratios.add(s.sensitivityRatio());
                blockRatios.get(block)
                           .add(s.sensitivityRatio());
            }
            if (isfToProfile != null && s.time() >= dynamicFrom) {
                isfDays.add(data.localDate(s.time()));
                isfRatios.add(isfToProfile);
                blockIsf.get(block)
                        .add(isfToProfile);
            }
            byDay.computeIfAbsent(data.localDate(s.time()), d -> new ArrayList<>())
                 .add(new double[]{s.sensitivityRatio() == null ? Double.NaN : s.sensitivityRatio(),
                                   isfToProfile == null ? Double.NaN : isfToProfile});
        }

        List<LoopBlock> blocks = new ArrayList<>();
        for (int b = 0; b < 24; b++) {
            int n = Math.max(blockRatios.get(b)
                                        .size(), blockIsf.get(b)
                                                         .size());
            boolean enough = n >= MIN_BLOCK_SAMPLES;
            List<LoopState> runs = blockRuns.get(b);
            boolean enoughRuns = runs.size() >= MIN_BLOCK_SAMPLES;
            List<LoopState> fasting = runs.stream()
                                          .filter(LoopState::fasting)
                                          .toList();
            boolean enoughFasting = fasting.size() >= MIN_BLOCK_SAMPLES;
            blocks.add(new LoopBlock("%02d:00-%02d:00".formatted(b, (b + 1) % 24), n,
                                     enough ? Stats.r2(Stats.median(blockRatios.get(b))) : null,
                                     enough ? Stats.r2(Stats.median(blockIsf.get(b))) : null,
                                     enoughRuns ? Stats.r2(median(runs, LoopState::iob)) : null,
                                     enoughRuns ? Stats.r2(median(runs, LoopState::activityPerHour)) : null,
                                     enoughRuns ? Stats.r1(median(withCarbs(runs), LoopState::cob)) : null,
                                     enoughRuns ? pctOf(runs, LoopState::cob, v -> v > 0) : null,
                                     enoughRuns ? Stats.r1(median(runs, LoopState::deviation)) : null,
                                     fasting.size(),
                                     enoughFasting ? Stats.r2(median(fasting, LoopState::basalIob)) : null,
                                     enoughFasting ? pctOf(fasting, LoopState::basalIob, v -> v < 0) : null,
                                     enoughFasting ? Stats.r1(median(fasting, LoopState::deviation)) : null,
                                     enoughFasting ? pctOf(fasting, LoopState::deviation, v -> v > 0) : null));
        }

        List<LoopDay> days = new ArrayList<>();
        LocalDate firstShown = data.localDate(data.endMillis() - 1)
                                   .minusDays(DAYS_SHOWN - 1L);
        byDay.forEach((day, values) -> {
            if (day.isBefore(firstShown)) {
                return;
            }
            List<Double> r = new ArrayList<>();
            List<Double> i = new ArrayList<>();
            for (double[] v : values) {
                if (!Double.isNaN(v[0])) {
                    r.add(v[0]);
                }
                if (!Double.isNaN(v[1])) {
                    i.add(v[1]);
                }
            }
            double[] ra = Stats.toArray(r);
            List<LoopState> runs = runsByDay.getOrDefault(day, List.of());
            double[] iobs = Stats.toArray(values(runs, LoopState::iob));
            Map<String, Double> statusPct = statusPct(statusByDay.getOrDefault(day, List.of()));
            Double closed = statusPct.isEmpty() ? null : statusPct.getOrDefault(LoopState.CLOSED_LOOP, 0.0);
            Map<String, Double> other = new LinkedHashMap<>(statusPct);
            other.remove(LoopState.CLOSED_LOOP);
            days.add(new LoopDay(day.toString(), values.size(), Stats.r2(Stats.median(ra)),
                                 ra.length == 0 ? null : Stats.r2(java.util.Arrays.stream(ra)
                                                                                .min()
                                                                                .getAsDouble()),
                                 ra.length == 0 ? null : Stats.r2(java.util.Arrays.stream(ra)
                                                                                .max()
                                                                                .getAsDouble()),
                                 Stats.r2(Stats.median(i)), Stats.r2(Stats.median(iobs)),
                                 iobs.length == 0 ? null : Stats.r2(java.util.Arrays.stream(iobs)
                                                                                  .max()
                                                                                  .getAsDouble()),
                                 Stats.r2(median(runs, LoopState::basalIob)),
                                 pctOf(runs, LoopState::basalIob, v -> v < 0), pctOf(runs, LoopState::cob, v -> v > 0),
                                 sumOf(runs, v -> v > 0), sumOf(runs, v -> v < 0), closed, other,
                                 closed != null && closed < LOW_LOOP_PCT));
        });

        double[] r = Stats.toArray(ratios);
        Double median = Stats.r2(Stats.median(r));
        Double isfMedian = Stats.r2(Stats.median(isfRatios));
        int dayCount = byDay.size();
        List<Signal> signals = new ArrayList<>();
        signals.add(autosensSignal(median, dayCount, ratios.size()));
        Signal isf = isfSignal(isfMedian, isfDays.size(), isfRatios.size(), dynamicIsf);
        if (isf != null) {
            signals.add(isf);
        }
        if (dayCount >= MIN_DAYS) {
            signals.addAll(basalSignals(blocks));
        }
        days.stream()
            .filter(LoopDay::lowLoop)
            .map(d -> new Signal("pętla", d.date(), "dzień mniej wiarygodny", null, d.samples(), "wysoka",
                                 "pętla zamknięta tylko w %.0f%% dnia (%s)".formatted(d.pctClosedLoop(),
                                                                                       d.otherStatuses())))
            .forEach(signals::add);
        return new LoopAnalysis(states.size(), dayCount, data.loopError(), dynamicIsf,
                                dynamicIsf ? data.localDate(dynamicFrom)
                                                 .toString() : null, median,
                                Stats.r2(Stats.percentile(r, 10)), Stats.r2(Stats.percentile(r, 90)),
                                pct(ratios, v -> v >= HIGH), pct(ratios, v -> v <= LOW), isfMedian,
                                insulin(states, statuses), blocks, days, signals);
    }

    private static LoopInsulin insulin(List<LoopState> runs, List<String> statuses) {
        double[] iob = Stats.toArray(values(runs, LoopState::iob));
        List<LoopState> fasting = runs.stream()
                                      .filter(LoopState::fasting)
                                      .toList();
        Map<String, Double> statusPct = statusPct(statuses);
        return new LoopInsulin(Stats.r2(Stats.median(iob)), Stats.r2(Stats.percentile(iob, 10)),
                               Stats.r2(Stats.percentile(iob, 90)), Stats.r2(median(runs, LoopState::basalIob)),
                               pctOf(runs, LoopState::basalIob, v -> v < 0),
                               Stats.r2(median(runs, LoopState::activityPerHour)),
                               Stats.r1(median(withCarbs(runs), LoopState::cob)), pctOf(runs, LoopState::cob, v -> v > 0),
                               Stats.r1(median(runs, LoopState::deviation)),
                               Stats.r1(median(fasting, LoopState::deviation)),
                               pctOf(fasting, LoopState::deviation, v -> v > 0),
                               statusPct.isEmpty() ? null : statusPct.getOrDefault(LoopState.CLOSED_LOOP, 0.0),
                               statusPct);
    }

    /**
     * Basal hints from the fasting runs of each clock hour, neighbouring hours with the same direction joined into
     * one range.
     */
    static List<Signal> basalSignals(List<LoopBlock> blocks) {
        String[] directions = new String[24];
        String[] details = new String[24];
        for (int h = 0; h < 24; h++) {
            LoopBlock b = blocks.get(h);
            if (b.fastingSamples() < MIN_HINT_SAMPLES) {
                continue;
            }
            List<String> found = new ArrayList<>();
            if (b.pctBasalIobNegative() != null && b.pctBasalIobNegative() >= HINT_SHARE
                    && b.basalIobFasting() != null && b.basalIobFasting() < 0) {
                found.add("baza za wysoka (pętla na czczo obcina bazę)");
            }
            if (b.pctDeviationPositive() != null && b.deviationFasting() != null) {
                if (b.pctDeviationPositive() >= HINT_SHARE && b.deviationFasting() >= 1) {
                    found.add("baza za słaba (na czczo glikemia rośnie mimo insuliny)");
                } else if (100 - b.pctDeviationPositive() >= HINT_SHARE && b.deviationFasting() <= -1) {
                    found.add("baza za mocna (na czczo glikemia spada szybciej niż z insuliny)");
                }
            }
            if (!found.isEmpty()) {
                directions[h] = String.join("; ", found);
            }
        }
        List<Signal> result = new ArrayList<>();
        int h = 0;
        while (h < 24) {
            if (directions[h] == null) {
                h++;
                continue;
            }
            int end = h;
            while (end + 1 < 24 && directions[h].equals(directions[end + 1])) {
                end++;
            }
            int samples = Integer.MAX_VALUE;
            StringBuilder sb = new StringBuilder();
            for (int k = h; k <= end; k++) {
                LoopBlock b = blocks.get(k);
                samples = Math.min(samples, b.fastingSamples());
                sb.append(sb.isEmpty() ? "" : "; ")
                  .append("%02d: basalIOB %s U, ujemne %s%%, Dev %s (dodatnie %s%%)".formatted(k, b.basalIobFasting(),
                                                                                         b.pctBasalIobNegative(),
                                                                                         b.deviationFasting(),
                                                                                         b.pctDeviationPositive()));
            }
            result.add(new Signal("baza (pętla)", "%02d:00-%02d:00".formatted(h, (end + 1) % 24), directions[h],
                                  null, samples, samples >= 2 * MIN_HINT_SAMPLES ? "średnia" : "niska",
                                  "przebiegi pętli na czczo (COB 0, insulina bolusowa < 0,5 U): " + sb
                                          + ". Zmiana bazy działa z opóźnieniem ok. 1 h – zmieniaj od godziny wcześniej; "
                                          + "porównaj z get_settings_signals."));
            h = end + 1;
        }
        return result;
    }

    private static List<Double> values(List<LoopState> runs, java.util.function.Function<LoopState, Double> field) {
        return runs.stream()
                   .map(field)
                   .filter(java.util.Objects::nonNull)
                   .toList();
    }

    private static Double median(List<LoopState> runs, java.util.function.Function<LoopState, Double> field) {
        return Stats.median(values(runs, field));
    }

    private static List<LoopState> withCarbs(List<LoopState> runs) {
        return runs.stream()
                   .filter(s -> s.cob() != null && s.cob() > 0)
                   .toList();
    }

    private static Double pctOf(List<LoopState> runs, java.util.function.Function<LoopState, Double> field,
                                java.util.function.DoublePredicate test) {
        return pct(values(runs, field), test);
    }

    /** Sum of the deviations matching {@code test}, mg/dl; null without deviations. */
    private static Double sumOf(List<LoopState> runs, java.util.function.DoublePredicate test) {
        List<Double> dev = values(runs, LoopState::deviation);
        return dev.isEmpty() ? null : Stats.r1(dev.stream()
                                                  .mapToDouble(Double::doubleValue)
                                                  .filter(test)
                                                  .sum());
    }

    private static Map<String, Double> statusPct(List<String> statuses) {
        Map<String, Long> counts = new java.util.TreeMap<>();
        statuses.forEach(st -> counts.merge(st, 1L, Long::sum));
        Map<String, Double> result = new LinkedHashMap<>();
        counts.entrySet()
              .stream()
              .sorted(Map.Entry.<String, Long>comparingByValue()
                               .reversed())
              .forEach(e -> result.put(e.getKey(), Stats.r1(e.getValue() * 100.0 / statuses.size())));
        return result;
    }

    static Signal autosensSignal(Double median, int days, int samples) {
        if (median == null || days < MIN_DAYS) {
            return new Signal("autosens", "cała doba", "brak danych", null, days, "brak",
                              "za mało dni z wynikami pętli (devicestatus) albo autosens nie przesyła współczynnika");
        }
        String confidence = days >= 2 * MIN_DAYS ? "średnia" : "niska";
        String details = "mediana współczynnika autosens %.2f z %d przebiegów pętli w %d dniach".formatted(median,
                                                                                                         samples,
                                                                                                         days);
        if (median >= HIGH) {
            return new Signal("autosens", "cała doba", "profil za słaby (pętla stale wykrywa oporność)",
                              Stats.r1(Math.min(20, (median - 1) * 100)), days, confidence,
                              details + "; rozważ mocniejszą bazę/niższy ISF zamiast polegać na autosens");
        }
        if (median <= LOW) {
            return new Signal("autosens", "cała doba", "profil za mocny (pętla stale wykrywa wrażliwość)",
                              Stats.r1(Math.min(20, (1 - median) * 100)), days, confidence,
                              details + "; rozważ słabszą bazę/wyższy ISF");
        }
        return new Signal("autosens", "cała doba", "bez zmian", null, days, confidence, details);
    }

    static Signal isfSignal(Double median, int days, int samples, boolean dynamicIsf) {
        if (median == null || days < MIN_DAYS) {
            return null;
        }
        String source = dynamicIsf ? "Dynamic ISF" : "ISF użyty przez pętlę";
        String details = "mediana %s / ISF profilu = %.2f (%d przebiegów, %d dni)".formatted(source, median, samples,
                                                                                            days);
        String confidence = days >= 2 * MIN_DAYS ? "średnia" : "niska";
        if (median < 0.85) {
            return new Signal("ISF pętli", "cała doba", dynamicIsf
                    ? "pętla stale obniża ISF (ISF profilu za wysoki albo współczynnik Dynamic ISF za duży)"
                    : "pętla stale obniża ISF (ISF profilu za wysoki)", Stats.r1(Math.min(20, (1 - median) * 100)),
                              days, confidence, details);
        }
        if (median > 1.15) {
            return new Signal("ISF pętli", "cała doba", dynamicIsf
                    ? "pętla stale podnosi ISF (ISF profilu za niski albo współczynnik Dynamic ISF za mały)"
                    : "pętla stale podnosi ISF (ISF profilu za niski)", Stats.r1(Math.min(20, (median - 1) * 100)),
                              days, confidence, details);
        }
        return new Signal("ISF pętli", "cała doba", "bez zmian", null, days, confidence, details);
    }

    private static Double pct(List<Double> values, java.util.function.DoublePredicate test) {
        if (values.isEmpty()) {
            return null;
        }
        return Stats.r1(values.stream()
                              .filter(test::test)
                              .count() * 100.0 / values.size());
    }
}
