package pl.diabetes.calculator.report.data;

import pl.diabetes.calculator.model.nightscout.response.GlucoseEntry;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * CGM readings sorted by time, duplicates (readings less than a minute apart) removed.
 */
public class GlucoseSeries {

    /** Readings further apart than this from a requested moment are not used for it. */
    public static final long DEFAULT_TOLERANCE = 10 * 60_000L;

    private final long[] times;
    private final int[] values;

    public GlucoseSeries(List<GlucoseEntry> entries) {
        List<GlucoseEntry> sorted = entries.stream()
                                           .filter(e -> e.getSgv() != null && e.getSgv() >= 20 && e.getSgv() <= 600)
                                           .sorted(Comparator.comparingLong(GlucoseEntry::getDate))
                                           .toList();
        List<GlucoseEntry> unique = new ArrayList<>();
        for (GlucoseEntry e : sorted) {
            if (unique.isEmpty() || e.getDate() - unique.get(unique.size() - 1)
                                                        .getDate() >= 60_000) {
                unique.add(e);
            }
        }
        times = unique.stream()
                      .mapToLong(GlucoseEntry::getDate)
                      .toArray();
        values = unique.stream()
                       .mapToInt(GlucoseEntry::getSgv)
                       .toArray();
    }

    public int size() {
        return times.length;
    }

    public long time(int i) {
        return times[i];
    }

    public int value(int i) {
        return values[i];
    }

    /** Index of the first reading at or after {@code time}. */
    public int indexFrom(long time) {
        int i = Arrays.binarySearch(times, time);
        return i >= 0 ? i : -i - 1;
    }

    /** Values with {@code from <= time < to}. */
    public int[] values(long from, long to) {
        return Arrays.copyOfRange(values, indexFrom(from), Math.max(indexFrom(from), indexFrom(to)));
    }

    public long[] times(long from, long to) {
        return Arrays.copyOfRange(times, indexFrom(from), Math.max(indexFrom(from), indexFrom(to)));
    }

    /** The reading nearest to {@code time}, or null when none is within {@code tolerance}. */
    public Integer near(long time, long tolerance) {
        int i = indexFrom(time);
        Integer best = null;
        long bestDistance = Long.MAX_VALUE;
        for (int j = Math.max(0, i - 1); j <= Math.min(times.length - 1, i); j++) {
            long distance = Math.abs(times[j] - time);
            if (distance <= tolerance && distance < bestDistance) {
                best = values[j];
                bestDistance = distance;
            }
        }
        return best;
    }

    public Integer near(long time) {
        return near(time, DEFAULT_TOLERANCE);
    }

    /** Least-squares slope in mg/dl per hour of the readings in the range, or null with fewer than 6 readings. */
    public Double slopePerHour(long from, long to) {
        int a = indexFrom(from);
        int b = indexFrom(to);
        if (b - a < 6) {
            return null;
        }
        double meanT = 0;
        double meanV = 0;
        for (int i = a; i < b; i++) {
            meanT += (times[i] - from) / 3_600_000.0;
            meanV += values[i];
        }
        meanT /= (b - a);
        meanV /= (b - a);
        double num = 0;
        double den = 0;
        for (int i = a; i < b; i++) {
            double t = (times[i] - from) / 3_600_000.0 - meanT;
            num += t * (values[i] - meanV);
            den += t * t;
        }
        return den == 0 ? null : num / den;
    }
}
