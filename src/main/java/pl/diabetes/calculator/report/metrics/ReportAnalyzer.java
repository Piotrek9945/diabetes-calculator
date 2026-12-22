package pl.diabetes.calculator.report.metrics;

import pl.diabetes.calculator.bolus.MealBolusProperties;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.config.SnackSignalProperties;
import pl.diabetes.calculator.config.WbtEcarbsProperties;
import pl.diabetes.calculator.report.ReportProperties;
import pl.diabetes.calculator.report.data.ProfileTimeline;
import pl.diabetes.calculator.report.data.ReportData;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Computes {@link ReportAnalysis} from {@link ReportData}. No network, no AI.
 */
@Component
public class ReportAnalyzer {

    /** Settings hints use only recent data: older weeks may have had other settings. */
    public static final int SETTINGS_DAYS = 28;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final ReportProperties properties;
    private final WbtEcarbsProperties wbtEcarbs;
    private final MealBolusProperties mealBolus;
    private final SnackSignalProperties snackSignal;

    @Autowired
    public ReportAnalyzer(ReportProperties properties, WbtEcarbsProperties wbtEcarbs, MealBolusProperties mealBolus,
                          SnackSignalProperties snackSignal) {
        this.properties = properties;
        this.wbtEcarbs = wbtEcarbs;
        this.mealBolus = mealBolus;
        this.snackSignal = snackSignal;
    }

    /** With the default {@code wbt-ecarbs} and {@code meal-bolus} rules. */
    public ReportAnalyzer(ReportProperties properties) {
        this(properties, new WbtEcarbsProperties(), new MealBolusProperties(), new SnackSignalProperties());
    }

    public ReportAnalysis analyze(ReportData data) {
        long weekStart = data.weekStartMillis();
        long end = data.endMillis();
        long history = data.historyStartMillis();
        GlucoseMetrics week = GlucoseMetricsCalculator.metrics(data, weekStart, end);
        MealImpactAnalyzer.MealAnalysis meals = MealImpactAnalyzer.analyze(data, history, end);
        long settingsFrom = Math.max(history, end - SETTINGS_DAYS * ReportData.DAY);
        List<MealOutcome> recentMeals = meals.outcomes()
                                             .stream()
                                             .filter(m -> m.startMillis() >= settingsFrom)
                                             .toList();
        List<MealOutcome> weekMeals = meals.outcomes()
                                           .stream()
                                           .filter(m -> m.startMillis() >= weekStart)
                                           .toList();
        WearableAnalyzer.WearableSummary wearable = WearableAnalyzer.summarize(data);
        LoopStateAnalyzer.LoopAnalysis loop = LoopStateAnalyzer.analyze(data);
        List<String> switches = data.profiles()
                                    .switches()
                                    .stream()
                                    .filter(s -> s.start() >= weekStart - ReportData.WEEK)
                                    .map(this::describe)
                                    .map(s -> s.formatted(data.zone()))
                                    .toList();
        return new ReportAnalysis(data.localDate(weekStart)
                                      .toString(), data.localDate(end - 1)
                                                       .toString(), week,
                                  GlucoseMetricsCalculator.metrics(data, weekStart - ReportData.WEEK, weekStart),
                                  GlucoseMetricsCalculator.weeklyTrend(data, 4),
                                  GlucoseMetricsCalculator.metrics(data, history, end),
                                  GlucoseMetricsCalculator.days(data, weekStart, end),
                                  GlucoseMetricsCalculator.hourly(data, weekStart, end),
                                  GlucoseMetricsCalculator.events(data.glucose(), weekStart, end, data.zone()),
                                  SettingsSignalsCalculator.currentProfile(data),
                                  SettingsSignalsCalculator.profileForAgent(data), switches,
                                  SettingsSignalsCalculator.calculate(data, recentMeals, settingsFrom, end, loop),
                                  meals,
                                  weekMeals, FactorAnalyzer.analyze(data, history, end),
                                  RiskAssessmentCalculator.assess(GlucoseMetricsCalculator.metrics(data,
                                                                                                   end - 14 * ReportData.DAY,
                                                                                                   end),
                                                                  data.healthRecords(), properties.getPatient(),
                                                                  data.localDate(end - 1),
                                                                  wearable.homeBloodPressure(),
                                                                  data.offeredChecks()),
                                  DataCompletenessAnalyzer.analyze(data, week), data.notes()
                                                                                    .stream()
                                                                                    .filter(n -> n.time()
                                                                                                  .toEpochMilli()
                                                                                            >= weekStart)
                                                                                    .toList(),
                                  loop, wearable, WbtCalibrationAnalyzer.analyze(data, meals.outcomes(), wbtEcarbs),
                                  BolusCalibrationAnalyzer.analyze(data, meals.outcomes(), mealBolus),
                                  SnackSignalAnalyzer.analyze(data, meals.outcomes(), snackSignal.getEatenShare()));
    }

    private Describer describe(ProfileTimeline.Switch s) {
        return new Describer(s);
    }

    private record Describer(ProfileTimeline.Switch s) {
        String formatted(java.time.ZoneId zone) {
            return "%s: %s %d%%%s".formatted(TIME.format(Instant.ofEpochMilli(s.start())
                                                                .atZone(zone)), s.profile(), s.percentage(),
                                             s.durationMillis() > 0 ? " na %d min".formatted(
                                                     s.durationMillis() / 60_000) : " (stała)");
        }
    }
}
