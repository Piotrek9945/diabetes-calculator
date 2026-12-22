package pl.diabetes.calculator.report.metrics;

import pl.diabetes.calculator.report.data.GlucoseSeries;
import pl.diabetes.calculator.report.data.InsulinDelivery;
import pl.diabetes.calculator.report.data.MealEpisode;
import pl.diabetes.calculator.report.data.ReportData;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic CGM statistics. Sources: international consensus on time in range (Battelino et al., Diabetes Care
 * 2019), GMI (Bergenstal et al. 2018: 3.31 + 0.02392 x mean mg/dl), LBGI/HBGI (Kovatchev), Glycemia Risk Index
 * (Klonoff et al. 2023).
 */
public final class GlucoseMetricsCalculator {

    public static final int VERY_LOW = 54;
    public static final int LOW = 70;
    public static final int HIGH = 180;
    public static final int TIGHT_HIGH = 140;
    public static final int VERY_HIGH = 250;
    /** An event needs at least 15 minutes beyond the threshold (consensus definition). */
    static final long EVENT_MIN = 15 * 60_000L;
    private static final long READING = 5 * 60_000L;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /**
     * Event types (episodes of at least 15 min). Below 54 is level 2 hypoglycaemia ("clinically significant") of the
     * consensus; level 3 ("severe") needs another person's help and cannot be seen in CGM data. A below-54 episode is
     * also inside a below-70 one.
     */
    public static final String HYPO = "hipo <70";
    public static final String HYPO_LEVEL2 = "hipo <54 (poziom 2)";
    public static final String HYPER = "hiper >250";

    public record GlucoseEvent(String type, @com.fasterxml.jackson.annotation.JsonIgnore long startMillis, String start, int durationMin, int extreme) {
    }

    public record DayStats(String date, String weekday, Double coveragePct, Double mean, Double inRangePct,
                           Double belowPct, Double abovePct, Double cv, Integer min, Integer max, Double carbs,
                           Double insulin, int hypoEvents) {
    }

    public record HourStats(int hour, int readings, Double p5, Double p25, Double p50, Double p75, Double p95) {
    }

    private GlucoseMetricsCalculator() {
    }

    public static GlucoseMetrics metrics(ReportData data, long from, long to) {
        long effectiveFrom = Math.max(from, data.dataStartMillis());
        int[] v = data.glucose()
                      .values(effectiveFrom, to);
        double days = Math.max(0, (to - effectiveFrom) / (double) ReportData.DAY);
        String fromText = data.localDate(from)
                              .toString();
        String toText = data.localDate(to - 1)
                            .toString();
        if (v.length == 0) {
            return new GlucoseMetrics(fromText, toText, (int) Math.round(days), 0, 0.0, null, null, null, null, null,
                                      null, null, null, null, null, null, null, null, null, 0, 0, 0, null, null, null,
                                      null, null);
        }
        double[] d = Stats.toArray(v);
        double n = v.length;
        double veryLow = count(v, Integer.MIN_VALUE, VERY_LOW - 1) / n * 100;
        double low = count(v, VERY_LOW, LOW - 1) / n * 100;
        double inRange = count(v, LOW, HIGH) / n * 100;
        double tight = count(v, LOW, TIGHT_HIGH) / n * 100;
        double high = count(v, HIGH + 1, VERY_HIGH) / n * 100;
        double veryHigh = count(v, VERY_HIGH + 1, Integer.MAX_VALUE) / n * 100;
        double mean = Stats.mean(d);
        Double sd = Stats.sd(d);
        double gri = Math.min(100, 3.0 * veryLow + 2.4 * low + 1.6 * veryHigh + 0.8 * high);
        double lbgi = 0;
        double hbgi = 0;
        for (int value : v) {
            double f = 1.509 * (Math.pow(Math.log(value), 1.084) - 5.381);
            double risk = 10 * f * f;
            if (f < 0) {
                lbgi += risk;
            } else {
                hbgi += risk;
            }
        }
        List<GlucoseEvent> events = events(data.glucose(), effectiveFrom, to, data.zone());
        InsulinDelivery.Sum insulin = data.insulin()
                                          .sum(effectiveFrom, to);
        double carbs = data.meals()
                           .stream()
                           .filter(m -> m.start() >= effectiveFrom && m.start() < to)
                           .mapToDouble(MealEpisode::totalCarbs)
                           .sum();
        double perDay = days <= 0 ? Double.NaN : 1 / days;
        double expected = (to - effectiveFrom) / (double) READING;
        return new GlucoseMetrics(fromText, toText, (int) Math.round(days), v.length,
                                  Stats.r1(Math.min(100, n / expected * 100)), Stats.r1(mean), Stats.r1(sd),
                                  sd == null ? null : Stats.r1(sd / mean * 100), Stats.r1(3.31 + 0.02392 * mean),
                                  Stats.r1(veryLow), Stats.r1(low), Stats.r1(inRange), Stats.r1(tight),
                                  Stats.r1(high), Stats.r1(veryHigh), Stats.r1(lbgi / n), Stats.r1(hbgi / n),
                                  Stats.r1(gri), griZone(gri), countType(events, HYPO),
                                  countType(events, HYPO_LEVEL2), countType(events, HYPER),
                                  Stats.r1(insulin.total() * perDay), Stats.r1(insulin.delivered * perDay),
                                  Stats.r1(insulin.bolus * perDay), Stats.r1(insulin.smb * perDay),
                                  Stats.r1(carbs * perDay));
    }

    static String griZone(double gri) {
        if (gri <= 20) {
            return "A";
        }
        if (gri <= 40) {
            return "B";
        }
        if (gri <= 60) {
            return "C";
        }
        return gri <= 80 ? "D" : "E";
    }

    private static int count(int[] values, int min, int max) {
        int c = 0;
        for (int v : values) {
            if (v >= min && v <= max) {
                c++;
            }
        }
        return c;
    }

    private static int countType(List<GlucoseEvent> events, String type) {
        return (int) events.stream()
                           .filter(e -> e.type()
                                         .equals(type))
                           .count();
    }

    /**
     * Hypo (&lt;70), severe hypo (&lt;54) and hyper (&gt;250) episodes of at least 15 minutes. A gap of more than 15
     * minutes without readings ends an episode.
     */
    public static List<GlucoseEvent> events(GlucoseSeries glucose, long from, long to, java.time.ZoneId zone) {
        List<GlucoseEvent> events = new ArrayList<>();
        events.addAll(runs(glucose, from, to, HYPO, v -> v < LOW, true, zone));
        events.addAll(runs(glucose, from, to, HYPO_LEVEL2, v -> v < VERY_LOW, true, zone));
        events.addAll(runs(glucose, from, to, HYPER, v -> v > VERY_HIGH, false, zone));
        events.sort((a, b) -> Long.compare(a.startMillis(), b.startMillis()));
        return events;
    }

    private static List<GlucoseEvent> runs(GlucoseSeries g, long from, long to, String type,
                                           java.util.function.IntPredicate beyond, boolean low,
                                           java.time.ZoneId zone) {
        List<GlucoseEvent> result = new ArrayList<>();
        int a = g.indexFrom(from);
        int b = g.indexFrom(to);
        int runStart = -1;
        int extreme = 0;
        for (int i = a; i <= b; i++) {
            boolean inside = i < b && beyond.test(g.value(i));
            boolean gap = i < b && runStart >= 0 && g.time(i) - g.time(i - 1) > EVENT_MIN;
            if (runStart >= 0 && (!inside || gap)) {
                long end = g.time(i - 1) + READING;
                if (end - g.time(runStart) >= EVENT_MIN) {
                    result.add(new GlucoseEvent(type, g.time(runStart), TIME.format(java.time.Instant.ofEpochMilli(
                                                                                                     g.time(runStart))
                                                                                             .atZone(zone)),
                                                (int) ((end - g.time(runStart)) / 60_000), extreme));
                }
                runStart = -1;
            }
            if (inside && runStart < 0) {
                runStart = i;
                extreme = g.value(i);
            } else if (inside) {
                extreme = low ? Math.min(extreme, g.value(i)) : Math.max(extreme, g.value(i));
            }
        }
        return result;
    }

    public static List<DayStats> days(ReportData data, long from, long to) {
        List<DayStats> days = new ArrayList<>();
        LocalDate first = data.localDate(from);
        LocalDate last = data.localDate(to - 1);
        for (LocalDate day = first; !day.isAfter(last); day = day.plusDays(1)) {
            long start = Math.max(from, data.startOfDay(day));
            long end = Math.min(to, data.startOfDay(day.plusDays(1)));
            int[] v = data.glucose()
                          .values(start, end);
            double[] d = Stats.toArray(v);
            double n = v.length;
            InsulinDelivery.Sum insulin = data.insulin()
                                              .sum(start, end);
            double carbs = data.meals()
                               .stream()
                               .filter(m -> m.start() >= start && m.start() < end)
                               .mapToDouble(MealEpisode::totalCarbs)
                               .sum();
            Double mean = Stats.mean(d);
            Double sd = Stats.sd(d);
            days.add(new DayStats(day.toString(), weekday(day), Stats.r1(Math.min(100, n / ((end - start)
                    / (double) READING) * 100)), Stats.r1(mean), n == 0 ? null : Stats.r1(count(v, LOW, HIGH) / n * 100),
                                  n == 0 ? null : Stats.r1(count(v, Integer.MIN_VALUE, LOW - 1) / n * 100),
                                  n == 0 ? null : Stats.r1(count(v, HIGH + 1, Integer.MAX_VALUE) / n * 100),
                                  sd == null ? null : Stats.r1(sd / mean * 100),
                                  n == 0 ? null : java.util.Arrays.stream(v)
                                                                  .min()
                                                                  .getAsInt(),
                                  n == 0 ? null : java.util.Arrays.stream(v)
                                                                  .max()
                                                                  .getAsInt(), Stats.r1(carbs),
                                  Stats.r1(insulin.total()), countType(runs(data.glucose(), start, end, HYPO,
                                                                            x -> x < LOW, true, data.zone()), HYPO)));
        }
        return days;
    }

    public static String weekday(LocalDate day) {
        return switch (day.getDayOfWeek()) {
            case MONDAY -> "pon";
            case TUESDAY -> "wt";
            case WEDNESDAY -> "śr";
            case THURSDAY -> "czw";
            case FRIDAY -> "pt";
            case SATURDAY -> "sob";
            case SUNDAY -> "nd";
        };
    }

    /** Percentiles of the readings for each hour of the day (local time), for the AGP-style chart. */
    public static List<HourStats> hourly(ReportData data, long from, long to) {
        List<List<Double>> byHour = new ArrayList<>();
        for (int h = 0; h < 24; h++) {
            byHour.add(new ArrayList<>());
        }
        GlucoseSeries g = data.glucose();
        for (int i = g.indexFrom(from); i < g.indexFrom(to); i++) {
            int hour = java.time.Instant.ofEpochMilli(g.time(i))
                                        .atZone(data.zone())
                                        .getHour();
            byHour.get(hour)
                  .add((double) g.value(i));
        }
        List<HourStats> result = new ArrayList<>();
        for (int h = 0; h < 24; h++) {
            double[] d = Stats.toArray(byHour.get(h));
            result.add(new HourStats(h, d.length, Stats.r1(Stats.percentile(d, 5)), Stats.r1(Stats.percentile(d, 25)),
                                     Stats.r1(Stats.percentile(d, 50)), Stats.r1(Stats.percentile(d, 75)),
                                     Stats.r1(Stats.percentile(d, 95))));
        }
        return result;
    }

    /** Metrics of the last {@code weeks} 7-day periods ending at the report end, oldest first. */
    public static List<GlucoseMetrics> weeklyTrend(ReportData data, int weeks) {
        List<GlucoseMetrics> trend = new ArrayList<>();
        for (int w = weeks - 1; w >= 0; w--) {
            long to = data.endMillis() - w * ReportData.WEEK;
            trend.add(metrics(data, to - ReportData.WEEK, to));
        }
        return trend;
    }
}
