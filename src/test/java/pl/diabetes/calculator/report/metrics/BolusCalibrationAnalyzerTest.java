package pl.diabetes.calculator.report.metrics;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.bolus.MealBolusProperties;
import pl.diabetes.calculator.model.entity.MealBolus;
import pl.diabetes.calculator.report.ReportFixture;
import pl.diabetes.calculator.report.data.ReportData;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BolusCalibrationAnalyzerTest {

    private final ReportData base = new ReportFixture(LocalDate.of(2026, 12, 31), 40).build();
    private final MealBolusProperties rules = new MealBolusProperties();

    private long lunch(int daysBack) {
        return base.startOfDay(LocalDate.of(2026, 12, 30)
                                        .minusDays(daysBack)) + 13 * 3_600_000L;
    }

    private static MealOutcome meal(long start, boolean hypo, int peakRise, double carbRatio) {
        return new MealOutcome(start, "t", "obiad", 50, 0, List.of("makaron"), "kalkulator", 600.0, null, 110,
                               peakRise, 60, hypo ? 60 : 100, 120, 0, hypo, false, 8.0, 0.5, 10, true, false, 1, true,
                               50 * carbRatio, carbRatio, 1.0, 0.0, 0, hypo, null, null);
    }

    private static MealBolus dose(long at, double iob) {
        MealBolus b = new MealBolus();
        b.setCreatedAt(Instant.ofEpochMilli(at - 5 * 60_000L));
        b.setMealWindow("obiad");
        b.setCarbs(50.0);
        b.setProposedDose(8.0);
        b.setFullMealDose(8.9);
        b.setFraction(0.9);
        b.setBg(110);
        b.setIob(iob);
        b.setCob(0.0);
        b.setCarbRatio(5.6);
        return b;
    }

    private ReportData with(List<MealBolus> doses) {
        ReportData d = base;
        return new ReportData(d.zone(), d.historyStart(), d.weekStart(), d.end(), d.glucose(), d.treatments(),
                              d.insulin(), d.profiles(), d.meals(), d.injections(), d.localizatorError(), d.notes(),
                              d.healthRecords(), d.loopStates(), d.loopError(), d.wearable(), d.offeredChecks(),
                              d.wellbeing(), doses);
    }

    private BolusCalibrationAnalyzer.BolusCalibration run(int n, boolean hypo, int peak, double ratio) {
        List<MealOutcome> meals = new ArrayList<>();
        List<MealBolus> doses = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            meals.add(meal(lunch(i), hypo, peak, ratio));
            doses.add(dose(lunch(i), 0.5));
        }
        return BolusCalibrationAnalyzer.analyze(with(doses), meals, rules);
    }

    @Test
    void fewMealsGiveNoSuggestion() {
        BolusCalibrationAnalyzer.BolusCalibration c = run(5, true, 20, 0.7);

        assertThat(c.doses()).isEqualTo(5);
        assertThat(c.meals()).isEqualTo(5);
        assertThat(c.windows()
                    .get(1)
                    .signal()).isEqualTo("za mało danych");
        assertThat(c.suggestions()).isEmpty();
        assertThat(c.rules()).contains("meal-bolus.fraction-lunch 0.9", "meal-bolus.iob-weight 1.0");
    }

    @Test
    void hyposAfterLunchLowerItsFraction() {
        BolusCalibrationAnalyzer.BolusCalibration c = run(8, true, 20, 1.0);

        assertThat(c.windows()
                    .get(1)
                    .signal()).isEqualTo("zmniejszyć");
        assertThat(c.suggestions()).containsExactly("meal-bolus.fraction-lunch: 0.9 → 0.85");
        assertThat(c.recentMeals()
                    .get(0)
                    .calculation()).startsWith("8.9 × 90%");
    }

    @Test
    void highPeaksWithoutHyposRaiseItUpToTheLimit() {
        BolusCalibrationAnalyzer.BolusCalibration c = run(8, false, 80, 1.1);

        assertThat(c.suggestions()).containsExactly("meal-bolus.fraction-lunch: 0.9 → 0.95");
    }

    @Test
    void laterSubmissionsOfAMealReplaceEarlierOnesBecauseEachIsTheDoseOfAllFoodsSoFar() {
        long at = lunch(1);
        MealBolus first = dose(at, 0.5);
        first.setCarbs(20.0);
        first.setProposedDose(4.0);
        MealBolus second = dose(at, 0.5);
        second.setCreatedAt(first.getCreatedAt().plusSeconds(60));
        second.setCarbs(50.0);
        second.setProposedDose(8.0);

        BolusCalibrationAnalyzer.BolusCalibration c = BolusCalibrationAnalyzer.analyze(
                with(List.of(first, second)), List.of(meal(at, false, 40, 1.0)), rules);

        assertThat(c.recentMeals().get(0).dose()).isEqualTo(8.0);
        assertThat(c.recentMeals().get(0).carbs()).isEqualTo(50.0);
    }

    @Test
    void submissionsBeforeTheCumulativeDoseAreStillSummed() {
        long at = base.startOfDay(LocalDate.of(2026, 12, 5)) + 13 * 3_600_000L;
        MealBolus first = dose(at, 0.5);
        first.setCarbs(20.0);
        first.setProposedDose(4.0);
        MealBolus second = dose(at, 0.5);
        second.setCreatedAt(first.getCreatedAt().plusSeconds(60));
        second.setCarbs(30.0);
        second.setProposedDose(4.0);

        BolusCalibrationAnalyzer.BolusCalibration c = BolusCalibrationAnalyzer.analyze(
                with(List.of(first, second)), List.of(meal(at, false, 40, 1.0)), rules);

        assertThat(c.recentMeals().get(0).dose()).isEqualTo(8.0);
    }

    @Test
    void dosesWithoutAMealAreCountedButNotMatched() {
        ReportData data = with(List.of(dose(lunch(1), 0)));

        BolusCalibrationAnalyzer.BolusCalibration c = BolusCalibrationAnalyzer.analyze(data, List.of(), rules);

        assertThat(c.doses()).isEqualTo(1);
        assertThat(c.meals()).isZero();
    }

    @Test
    void hyposAfterActivityMakeTheReductionStronger() {
        List<MealOutcome> meals = new ArrayList<>();
        List<MealBolus> doses = new ArrayList<>();
        for (int i = 0; i < 13; i++) {
            boolean active = i < 5;
            meals.add(meal(lunch(i), active, 30, 1.0));
            MealBolus d = dose(lunch(i), 0.5);
            d.setSteps(active ? 3000 : 300);
            d.setActivityFactor(active ? 0.9 : 1.0);
            doses.add(d);
        }

        BolusCalibrationAnalyzer.BolusCalibration c = BolusCalibrationAnalyzer.analyze(with(doses), meals, rules);

        assertThat(c.activity()
                    .signal()).isEqualTo("mocniej zmniejszać");
        assertThat(c.suggestions()).contains("meal-bolus.activity-factor-low: 0.9 → 0.85",
                                             "meal-bolus.activity-factor-high: 0.8 → 0.75");
        assertThat(c.recentMeals()
                    .get(c.recentMeals()
                          .size() - 1)
                    .calculation()).contains("× ruch 90%");
        assertThat(c.rules()).contains("meal-bolus.steps-low 2000", "meal-bolus.activity-factor-high 0.8");
    }

    @Test
    void withoutStepsTheActivityPartHasTooFewData() {
        BolusCalibrationAnalyzer.BolusCalibration c = run(8, false, 30, 1.0);

        assertThat(c.activity()
                    .signal()).isEqualTo("za mało danych");
        assertThat(c.activity()
                    .suggestions()).isEmpty();
    }
}
