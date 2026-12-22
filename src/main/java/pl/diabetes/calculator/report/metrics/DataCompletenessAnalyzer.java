package pl.diabetes.calculator.report.metrics;

import pl.diabetes.calculator.injection.InjectionEvents.InjectionEvent;
import pl.diabetes.calculator.model.nightscout.response.Treatment;
import pl.diabetes.calculator.report.data.GlucoseSeries;
import pl.diabetes.calculator.report.data.MealEpisode;
import pl.diabetes.calculator.report.data.ReportData;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Gaps in the data that weaken the analysis: CGM coverage, days without logged meals, meals without composition,
 * glucose rises without logged carbs (probably an unlogged meal), site changes missing in the localizator.
 */
public final class DataCompletenessAnalyzer {

    static final int UNLOGGED_RISE = 60;
    private static final long HOUR = 3_600_000L;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    public record UnexplainedRise(String start, int from, int peak, int minutes) {
    }

    public record DataCompleteness(int historyDaysAvailable, Double weekCgmCoveragePct, List<String> lowCoverageDays,
                                   List<String> daysWithoutMeals, int weekMeals, int weekMealsWithoutComposition,
                                   List<UnexplainedRise> unexplainedRises, int siteChangesNotInLocalizator,
                                   String localizatorError, int weekNotes, int weekWatchDays,
                                   String loopStatusError) {
    }

    private DataCompletenessAnalyzer() {
    }

    public static DataCompleteness analyze(ReportData data, GlucoseMetrics week) {
        long from = data.weekStartMillis();
        long to = data.endMillis();
        List<String> lowCoverage = new ArrayList<>();
        List<String> noMeals = new ArrayList<>();
        for (var d : GlucoseMetricsCalculator.days(data, from, to)) {
            if (d.coveragePct() != null && d.coveragePct() < 70) {
                lowCoverage.add("%s (%.0f%%)".formatted(d.date(), d.coveragePct()));
            }
            if (d.carbs() == null || d.carbs() == 0) {
                noMeals.add(d.date());
            }
        }
        List<MealEpisode> weekMeals = data.meals()
                                          .stream()
                                          .filter(m -> m.start() >= from && m.start() < to)
                                          .toList();
        int withoutComposition = (int) weekMeals.stream()
                                                .filter(m -> m.foods()
                                                              .isEmpty())
                                                .count();
        int notes = (int) data.notes()
                              .stream()
                              .filter(n -> n.time()
                                            .toEpochMilli() >= from)
                              .count();
        int historyDays = (int) ((to - data.dataStartMillis()) / ReportData.DAY);
        return new DataCompleteness(historyDays, week.coveragePct(), lowCoverage, noMeals, weekMeals.size(),
                                    withoutComposition, unexplainedRises(data, from, to), siteChangesMissing(data, from,
                                                                                                             to),
                                    data.localizatorError(), notes, (int) data.wearable()
                                                                              .stream()
                                                                              .filter(w -> !w.getDate()
                                                                                             .isBefore(data.localDate(from)))
                                                                              .count(), data.loopError());
    }

    /**
     * Rises of at least {@link #UNLOGGED_RISE} mg/dl within 90 minutes with no carbs logged from 1 h before to 30 min
     * after their start and no correction for a missed meal. Overlapping rises are reported once.
     */
    static List<UnexplainedRise> unexplainedRises(ReportData data, long from, long to) {
        GlucoseSeries g = data.glucose();
        List<UnexplainedRise> result = new ArrayList<>();
        long lastReported = Long.MIN_VALUE;
        for (int i = g.indexFrom(from); i < g.indexFrom(to); i++) {
            long t = g.time(i);
            if (t < lastReported + 2 * HOUR) {
                continue;
            }
            int[] next = g.values(t, t + 90 * 60_000L);
            long[] nextTimes = g.times(t, t + 90 * 60_000L);
            int peak = g.value(i);
            int peakIndex = 0;
            for (int k = 0; k < next.length; k++) {
                if (next[k] > peak) {
                    peak = next[k];
                    peakIndex = k;
                }
            }
            if (peak - g.value(i) < UNLOGGED_RISE) {
                continue;
            }
            // the rise starts where glucose last sat at its lowest before the peak, not at the first qualifying sample
            int startIndex = 0;
            for (int k = 0; k <= peakIndex; k++) {
                if (next[k] <= next[startIndex]) {
                    startIndex = k;
                }
            }
            long start = nextTimes[startIndex];
            boolean carbs = data.meals()
                                .stream()
                                .anyMatch(m -> m.start() > start - HOUR && m.start() < start + 30 * 60_000L);
            if (carbs) {
                lastReported = start;
                continue;
            }
            result.add(new UnexplainedRise(TIME.format(Instant.ofEpochMilli(start)
                                                              .atZone(data.zone())), next[startIndex], peak,
                                           (int) ((nextTimes[peakIndex] - start) / 60_000)));
            lastReported = start;
        }
        return result;
    }

    private static int siteChangesMissing(ReportData data, long from, long to) {
        if (data.localizatorError() != null) {
            return 0;
        }
        int missing = 0;
        for (Treatment t : data.treatments()) {
            if (!t.is("Site Change") || t.getDate() == null || t.getDate() < from || t.getDate() >= to) {
                continue;
            }
            boolean found = false;
            for (InjectionEvent e : data.injections()) {
                if (e.infusionSet() && e.date() != null) {
                    long time = e.date()
                                 .atZone(data.zone())
                                 .toInstant()
                                 .toEpochMilli();
                    if (Math.abs(time - t.getDate()) < 12 * HOUR) {
                        found = true;
                    }
                }
            }
            if (!found) {
                missing++;
            }
        }
        return missing;
    }
}
