package pl.diabetes.calculator.report.metrics;

import pl.diabetes.calculator.report.data.MealEpisode;

/** Test access to package-private {@link MealImpactAnalyzer} helpers from other packages. */
public final class MealImpactAnalyzerAccess {

    private MealImpactAnalyzerAccess() {
    }

    public static double logged(MealEpisode m) {
        return MealImpactAnalyzer.logged(m);
    }
}
