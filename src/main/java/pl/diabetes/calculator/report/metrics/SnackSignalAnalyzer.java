package pl.diabetes.calculator.report.metrics;

import pl.diabetes.calculator.model.nightscout.response.Treatment;
import pl.diabetes.calculator.report.data.MealEpisode;
import pl.diabetes.calculator.report.data.MealEpisodeBuilder;
import pl.diabetes.calculator.report.data.ReportData;
import pl.diabetes.calculator.service.SnackSignalService;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Snack signals from the watch (docs §8.5, §8.12, AD-24) over the last {@link #DAYS} days, to tune their fixed grams
 * (5 / 10 / 15 / 20 g in the watch app). A signal is a valid carbs entry whose note starts with
 * {@link SnackSignalService#PREFIX}.
 * <ul>
 *   <li>hypo: a reading below 70 within 4 h after the signal, per signal; from {@link #MIN_SIGNALS} signals more than
 *   {@link #HYPO_MAX_PCT}% → lower the grams (stop rule);</li>
 *   <li>effective / logged carbs ({@link MealImpactAnalyzer}): only for blocks where signals are at least half of the
 *   logged carbs (a block cannot be split); from {@link #MIN_BLOCKS} such blocks a median above
 *   {@link MealImpactAnalyzer#RATIO_HIGH} → raise by 5 g, below {@link MealImpactAnalyzer#RATIO_LOW} → lower.</li>
 *   <li>{@code snack-signal.eaten-share} (AD-26): from {@link #MIN_SHARE_BLOCKS} such blocks the 20th percentile of the
 *   ratio, 0.3-0.8, when it differs from the current share by at least 0.1.</li>
 * </ul>
 * The code proposes; the user decides (and rebuilds the watch app).
 */
public final class SnackSignalAnalyzer {

    static final long DAYS = 28;
    static final int MIN_SIGNALS = 10;
    static final double HYPO_MAX_PCT = 10;
    static final int MIN_BLOCKS = 5;
    static final int MIN_SHARE_BLOCKS = 10;
    private static final double SHARE_PERCENTILE = 20;
    private static final double SHARE_MIN = 0.3;
    private static final double SHARE_MAX = 0.8;
    static final long HYPO_WINDOW = 4 * 3_600_000L;
    static final int LOW = 70;

    private SnackSignalAnalyzer() {
    }

    /**
     * @param count           signals in the period
     * @param bySize          grams → number of signals
     * @param hypo4h          signals followed by a reading below 70 within 4 h
     * @param hypoPct         their share, %
     * @param dominatedBlocks blocks where signals are at least half of the logged carbs (with a ratio)
     * @param medianRatio     median effective / logged carbs of those blocks
     * @param suggestions     code signals in Polish; "za mało danych" when there are too few
     * @param suggestedEatenShare another {@code snack-signal.eaten-share}; null = keep it or too little data
     */
    public record SnackSignals(int count, Map<Integer, Integer> bySize, int hypo4h, Double hypoPct,
                               int dominatedBlocks, Double medianRatio, List<String> suggestions,
                               Double suggestedEatenShare) {
    }

    public static SnackSignals analyze(ReportData data, List<MealOutcome> outcomes, double eatenShare) {
        long to = data.endMillis();
        return analyze(data, outcomes, Math.max(data.historyStartMillis(), to - DAYS * ReportData.DAY), to,
                       eatenShare);
    }

    static SnackSignals analyze(ReportData data, List<MealOutcome> outcomes, long from, long to, double eatenShare) {
        List<Treatment> signals = data.treatments()
                                      .stream()
                                      .filter(t -> !Boolean.FALSE.equals(t.getIsValid()))
                                      .filter(t -> t.getCarbs() != null && t.getCarbs() > 0 && t.getDate() != null)
                                      .filter(t -> SnackSignalService.isSignal(t.getNotes()))
                                      .filter(t -> t.getDate() >= from && t.getDate() < to)
                                      .toList();
        Map<Integer, Integer> bySize = new TreeMap<>();
        int hypo = 0;
        for (Treatment s : signals) {
            bySize.merge((int) Math.round(s.getCarbs()), 1, Integer::sum);
            int[] values = data.glucose()
                               .values(s.getDate(), s.getDate() + HYPO_WINDOW);
            for (int v : values) {
                if (v < LOW) {
                    hypo++;
                    break;
                }
            }
        }
        Double hypoPct = signals.isEmpty() ? null : 100.0 * hypo / signals.size();
        List<Double> ratios = dominatedBlockRatios(data, outcomes, signals, from, to);
        Double median = Stats.median(ratios);
        List<String> suggestions = new ArrayList<>();
        if (signals.size() >= MIN_SIGNALS && hypoPct > HYPO_MAX_PCT) {
            suggestions.add("obniżyć gramy sygnałów o 5 g: hipo w 4 h po %.0f%% sygnałów (próg %.0f%%)"
                                    .formatted(hypoPct, HYPO_MAX_PCT));
        } else if (ratios.size() >= MIN_BLOCKS && median > MealImpactAnalyzer.RATIO_HIGH) {
            suggestions.add("podnieść gramy sygnałów o 5 g (nie powyżej 3. kwartyla zapisanych przekąsek): "
                                    + "efektywne / wpisane %.2f".formatted(median));
        } else if (ratios.size() >= MIN_BLOCKS && median < MealImpactAnalyzer.RATIO_LOW) {
            suggestions.add("obniżyć gramy sygnałów o 5 g: efektywne / wpisane %.2f".formatted(median));
        } else if (signals.size() < MIN_SIGNALS && ratios.size() < MIN_BLOCKS) {
            suggestions.add("za mało danych");
        }
        return new SnackSignals(signals.size(), bySize, hypo, Stats.r1(hypoPct), ratios.size(), Stats.r1(median),
                                suggestions, suggestedShare(ratios, eatenShare));
    }

    static Double suggestedShare(List<Double> ratios, double current) {
        if (ratios.size() < MIN_SHARE_BLOCKS) {
            return null;
        }
        double low = Stats.percentile(Stats.toArray(ratios), SHARE_PERCENTILE);
        double share = Math.round(Math.max(SHARE_MIN, Math.min(SHARE_MAX, low)) * 10) / 10.0;
        return Math.abs(share - current) >= 0.0999 ? share : null;
    }

    /** Blocks as in {@link MealImpactAnalyzer} (meals less than 4 h apart) whose signals are ≥ half of the carbs. */
    private static List<Double> dominatedBlockRatios(ReportData data, List<MealOutcome> outcomes,
                                                     List<Treatment> signals, long from, long to) {
        List<MealEpisode> meals = data.meals();
        List<Double> result = new ArrayList<>();
        int start = 0;
        while (start < meals.size()) {
            int end = start;
            while (end + 1 < meals.size() && meals.get(end + 1)
                                                  .start() - meals.get(end)
                                                                  .start() < MealImpactAnalyzer.BLOCK_GAP) {
                end++;
            }
            long first = meals.get(start)
                              .start();
            long last = meals.get(end)
                             .start() + MealEpisodeBuilder.CLUSTER;
            double logged = meals.subList(start, end + 1)
                                 .stream()
                                 .mapToDouble(MealEpisode::totalCarbs)
                                 .sum();
            double signalled = signals.stream()
                                      .filter(s -> s.getDate() >= first && s.getDate() <= last)
                                      .mapToDouble(Treatment::getCarbs)
                                      .sum();
            Double ratio = outcomes.stream()
                                   .filter(o -> o.startMillis() >= first && o.startMillis() <= last)
                                   .map(MealOutcome::carbRatio)
                                   .filter(Objects::nonNull)
                                   .findFirst()
                                   .orElse(null);
            if (first >= from && first < to && logged > 0 && signalled * 2 >= logged && ratio != null) {
                result.add(ratio);
            }
            start = end + 1;
        }
        return result;
    }
}
