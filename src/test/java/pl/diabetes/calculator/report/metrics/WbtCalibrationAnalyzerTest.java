package pl.diabetes.calculator.report.metrics;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.config.WbtEcarbsProperties;
import pl.diabetes.calculator.report.ReportFixture;
import pl.diabetes.calculator.report.data.ReportData;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class WbtCalibrationAnalyzerTest {

    private static final LocalDate SINCE = LocalDate.of(2026, 12, 11);
    private final ReportData data = new ReportFixture(LocalDate.of(2026, 12, 31), 40).build();
    private final WbtEcarbsProperties rules = new WbtEcarbsProperties();

    private long day(LocalDate date) {
        return data.startOfDay(date) + 19 * 3_600_000L;
    }

    private static MealOutcome meal(long start, double wbt, boolean hypo6h, Double cobAtLow, Double maxCob,
                                    Integer lateRise) {
        return new MealOutcome(start, "t", "kolacja", 50, wbt * 5, List.of("pizza"), "kalkulator", 800.0, null, 120,
                               60, 60, hypo6h ? 60 : 90, 120, lateRise, hypo6h, false, 8.0, 1.5, 10, true, false, 1,
                               true, null, null, 1.0, 0.0, wbt, hypo6h, cobAtLow, maxCob);
    }

    private List<MealOutcome> after(int n, boolean hypo, Double cobAtLow, Integer lateRise) {
        List<MealOutcome> meals = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            meals.add(meal(day(SINCE.plusDays(i)), 3, hypo, cobAtLow, 80.0, lateRise));
        }
        return meals;
    }

    @Test
    void tooFewMealsUnderTheNewRulesGiveNoSignal() {
        WbtCalibrationAnalyzer.WbtCalibration c = WbtCalibrationAnalyzer.analyze(data, after(3, false, null, 20),
                                                                                  rules);

        assertThat(c.signal()).isEqualTo("za mało danych");
        assertThat(c.suggestion()).isNull();
        assertThat(c.reason()).startsWith("3 z 8 posiłków");
        assertThat(c.rules()).contains("wbt-ecarbs.factor: 0.5", "50%", "wbt-ecarbs.start-delay: PT1H");
    }

    @Test
    void hyposWithHighCobLowerTheFactor() {
        WbtCalibrationAnalyzer.WbtCalibration c = WbtCalibrationAnalyzer.analyze(data, after(8, true, 60.0, 10),
                                                                                  rules);

        assertThat(c.signal()).isEqualTo("zmniejszyć factor");
        assertThat(c.suggestion()).isEqualTo("wbt-ecarbs.factor: 0.5 → 0.4, wbt-ecarbs.max-factor: 0.7 → 0.6");
        assertThat(c.fit()
                    .hypoOverride()).isTrue();
    }

    @Test
    void lateRisesWithoutHyposRaiseTheFactor() {
        WbtCalibrationAnalyzer.WbtCalibration c = WbtCalibrationAnalyzer.analyze(data, after(8, false, null, 80),
                                                                                  rules);

        assertThat(c.signal()).isEqualTo("zwiększyć factor");
        assertThat(c.suggestion()).isEqualTo("wbt-ecarbs.factor: 0.6");
    }

    @Test
    void noChangeAtTheFactorLimit() {
        rules.setFactor(0.3);

        WbtCalibrationAnalyzer.WbtCalibration c = WbtCalibrationAnalyzer.analyze(data, after(8, true, 60.0, 10),
                                                                                  rules);

        assertThat(c.signal()).isEqualTo("bez zmian");
        assertThat(c.suggestion()).isNull();
    }

    @Test
    void comparesMealsOf28DaysBeforeTheChangeWithMealsSince() {
        List<MealOutcome> meals = new ArrayList<>(after(2, false, null, 20));
        meals.add(meal(day(SINCE.minusDays(1)), 4, true, 120.0, 160.0, 10));
        meals.add(meal(day(SINCE.minusDays(29)), 4, true, 120.0, 160.0, 10)); // too old
        meals.add(meal(day(SINCE.plusDays(3)), 0.5, false, null, 10.0, 70));

        WbtCalibrationAnalyzer.WbtCalibration c = WbtCalibrationAnalyzer.analyze(data, meals, rules);

        assertThat(c.periods()).extracting(WbtCalibrationAnalyzer.PeriodStats::period,
                                           WbtCalibrationAnalyzer.PeriodStats::group,
                                           WbtCalibrationAnalyzer.PeriodStats::meals,
                                           WbtCalibrationAnalyzer.PeriodStats::hypo6hPct)
                               .containsExactly(
                                       org.assertj.core.groups.Tuple.tuple("przed zmianą", "co najmniej 1 WBT", 1,
                                                                           100.0),
                                       org.assertj.core.groups.Tuple.tuple("przed zmianą", "ponad 2 WBT", 1, 100.0),
                                       org.assertj.core.groups.Tuple.tuple("po zmianie", "co najmniej 1 WBT", 2, 0.0),
                                       org.assertj.core.groups.Tuple.tuple("po zmianie", "ponad 2 WBT", 2, 0.0),
                                       org.assertj.core.groups.Tuple.tuple("po zmianie", "poniżej 1 WBT (bez eCarbs)",
                                                                           1, 0.0));
        assertThat(c.mealsAfter()).isEqualTo(2);
    }
}
