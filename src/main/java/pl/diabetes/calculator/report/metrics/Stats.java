package pl.diabetes.calculator.report.metrics;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Random;

/**
 * Small statistics helpers. Every result is rounded for the report; null means "not enough data".
 */
public final class Stats {

    private Stats() {
    }

    public static Double round(Double value, int decimals) {
        if (value == null || value.isNaN() || value.isInfinite()) {
            return null;
        }
        double f = Math.pow(10, decimals);
        return Math.round(value * f) / f;
    }

    public static Double r1(Double value) {
        return round(value, 1);
    }

    public static Double r2(Double value) {
        return round(value, 2);
    }

    public static Double mean(double[] values) {
        return values.length == 0 ? null : Arrays.stream(values)
                                                 .average()
                                                 .orElse(Double.NaN);
    }

    public static Double mean(Collection<Double> values) {
        return mean(values.stream()
                          .filter(v -> v != null && !v.isNaN())
                          .mapToDouble(Double::doubleValue)
                          .toArray());
    }

    public static Double sd(double[] values) {
        if (values.length < 2) {
            return null;
        }
        double mean = mean(values);
        double sum = 0;
        for (double v : values) {
            sum += (v - mean) * (v - mean);
        }
        return Math.sqrt(sum / (values.length - 1));
    }

    /** Linear-interpolated percentile, p in 0..100. */
    public static Double percentile(double[] values, double p) {
        if (values.length == 0) {
            return null;
        }
        double[] sorted = values.clone();
        Arrays.sort(sorted);
        double rank = p / 100 * (sorted.length - 1);
        int lo = (int) Math.floor(rank);
        int hi = (int) Math.ceil(rank);
        return sorted[lo] + (sorted[hi] - sorted[lo]) * (rank - lo);
    }

    public static Double median(double[] values) {
        return percentile(values, 50);
    }

    public static Double median(Collection<Double> values) {
        return median(values.stream()
                            .filter(v -> v != null && !v.isNaN())
                            .mapToDouble(Double::doubleValue)
                            .toArray());
    }

    public static double[] toArray(List<Double> values) {
        return values.stream()
                     .filter(v -> v != null && !v.isNaN())
                     .mapToDouble(Double::doubleValue)
                     .toArray();
    }

    public static double[] toArray(int[] values) {
        return Arrays.stream(values)
                     .asDoubleStream()
                     .toArray();
    }

    /**
     * Difference of means (a - b) with a 95% bootstrap interval; a fixed seed keeps the report reproducible.
     *
     * @return {difference, low, high}
     */
    public static double[] bootstrapMeanDifference(double[] a, double[] b, int iterations) {
        Random random = new Random(42);
        double[] diffs = new double[iterations];
        for (int it = 0; it < iterations; it++) {
            diffs[it] = resampledMean(a, random) - resampledMean(b, random);
        }
        Arrays.sort(diffs);
        return new double[]{mean(a) - mean(b), diffs[(int) (iterations * 0.025)],
                diffs[(int) (iterations * 0.975) - 1]};
    }

    private static double resampledMean(double[] values, Random random) {
        double sum = 0;
        for (int i = 0; i < values.length; i++) {
            sum += values[random.nextInt(values.length)];
        }
        return sum / values.length;
    }
}
