package pl.diabetes.calculator.report.metrics;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.config.WbtEcarbsProperties;
import pl.diabetes.calculator.report.ReportFixture;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class EcarbsModelFitterTest {

    private final WbtEcarbsProperties rules = new WbtEcarbsProperties();

    /** Meals at 1-6 WBT and 0-80 g carbs whose observed factor follows the given model exactly. */
    private List<EcarbsModelFitter.Sample> meals(int n, double factor, double perWbt, double lowCarb) {
        List<EcarbsModelFitter.Sample> samples = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            double wbt = 1 + i % 6;
            double carbs = (i * 7) % 5 * 20;
            double observed = factor + perWbt * (wbt - 2) + lowCarb * rules.lowCarbShare(carbs);
            samples.add(EcarbsModelFitter.Sample.single(i, wbt, carbs, observed, rules));
        }
        return samples;
    }

    private static EcarbsModelFitter.Param param(EcarbsModelFitter.Fit fit, String key) {
        return fit.params()
                  .stream()
                  .filter(p -> p.key()
                                .equals(key))
                  .findFirst()
                  .orElseThrow();
    }

    @Test
    void manyMealsMoveTheFitTowardsWhatTheyNeededAndTheStepIsLimited() {
        EcarbsModelFitter.Fit fit = EcarbsModelFitter.fit(meals(60, 0.65, 0.1, 0.25), 6, 1.0, rules, false);

        assertThat(fit.confidence()).isEqualTo("wysoka");
        EcarbsModelFitter.Param factor = param(fit, "wbt-ecarbs.factor");
        assertThat(factor.fitted()).isBetween(0.6, 0.65);
        assertThat(factor.suggested()).isEqualTo(0.6); // 0.5 + at most 0.1
        assertThat(factor.direction()).isEqualTo("zwiększyć");
        EcarbsModelFitter.Param perWbt = param(fit, "wbt-ecarbs.per-wbt");
        assertThat(perWbt.fitted()).isBetween(0.07, 0.12);
        assertThat(perWbt.suggested()).isEqualTo(0.075); // 0.05 + at most 0.025
        EcarbsModelFitter.Param lowCarb = param(fit, "wbt-ecarbs.low-carb");
        assertThat(lowCarb.fitted()).isBetween(0.2, 0.25);
        assertThat(lowCarb.suggested()).isEqualTo(0.15); // 0.1 + at most 0.05
        assertThat(fit.suggestions()).contains("wbt-ecarbs.factor: 0.5 → 0.6");
    }

    @Test
    void mealsThatBehaveAsTheModelGiveNoChange() {
        EcarbsModelFitter.Fit fit = EcarbsModelFitter.fit(meals(30, 0.5, 0.05, 0.1), 6, 1.0, rules, false);

        assertThat(param(fit, "wbt-ecarbs.factor").fitted()).isCloseTo(0.5, within(0.001));
        assertThat(fit.suggestions()).isEmpty();
    }

    @Test
    void aFewOddMealsDoNotDecide() {
        List<EcarbsModelFitter.Sample> samples = new ArrayList<>(meals(30, 0.5, 0.05, 0.1));
        for (int i = 0; i < 3; i++) {
            samples.add(EcarbsModelFitter.Sample.single(100 + i, 2, 40, 2.0, rules));
        }

        EcarbsModelFitter.Fit fit = EcarbsModelFitter.fit(samples, 6, 1.0, rules, false);

        assertThat(param(fit, "wbt-ecarbs.factor").fitted()).isCloseTo(0.5, within(0.04));
        assertThat(param(fit, "wbt-ecarbs.factor").suggested()).isNull();
    }

    @Test
    void fewMealsGiveNoSuggestion() {
        EcarbsModelFitter.Fit fit = EcarbsModelFitter.fit(meals(EcarbsModelFitter.MIN_MEALS - 1, 0.8, 0.1, 0.3), 0,
                                                          1.0, rules, false);

        assertThat(fit.confidence()).isEqualTo("za mało danych");
        assertThat(fit.suggestions()).isEmpty();
        assertThat(param(fit, "wbt-ecarbs.factor").fitted()).isGreaterThan(0.5); // shown, not proposed
    }

    @Test
    void hyposWithHighCobAllowOnlyDecreases() {
        EcarbsModelFitter.Fit fit = EcarbsModelFitter.fit(meals(60, 0.65, 0.1, 0.25), 6, 1.0, rules, true);

        assertThat(fit.suggestions()).containsExactly("wbt-ecarbs.factor: 0.5 → 0.4",
                                                      "wbt-ecarbs.max-factor: 0.7 → 0.6");
    }

    @Test
    void bandsCompareWhatMealsNeededWithTheCurrentModel() {
        EcarbsModelFitter.Fit fit = EcarbsModelFitter.fit(meals(30, 0.5, 0.05, 0.1), 6, 1.0, rules, false);

        assertThat(fit.bands()).extracting(EcarbsModelFitter.Band::group)
                               .contains("1-2 WBT", "2-4 WBT", "ponad 4 WBT", "węglowodany < 15 g");
        assertThat(fit.bands()
                      .get(0)
                      .medianObserved()).isEqualTo(fit.bands()
                                                      .get(0)
                                                      .medianModel());
    }

    @Test
    void observedFactorIsWhatTheMealNeededBeyondItsCarbsCorrectedByCarbOnlyMeals() {
        ReportFixture f = new ReportFixture(LocalDate.of(2026, 12, 31), 40).glucose(t -> 120);
        for (int d = 0; d < 6; d++) {
            LocalDate day = LocalDate.of(2026, 12, 20 + d);
            // carb-only breakfast: 50 g, 6 U at IC 10 → needed 60 g, r = 1.2
            f.carbs(f.at(day, 5, 50), 50, "• 1 sztuka bułka")
             .bolus(f.at(day, 5, 50), 6);
            // lunch: 40 g carbs (4.8 U at r 1.2), 3 WBT; loop SMB 0.9 U for the fat/protein
            f.carbs(f.at(day, 12, 0), 40, "• 1 sztuka stek")
             .bolus(f.at(day, 12, 0), 4.8)
             .extendedCarbs(f.at(day, 13, 0), 19, 300, "• 1 sztuka stek\n〰 eCarbs 63% z 3,0 WBT")
             .smb(f.at(day, 15, 0), 0.9);
        }

        EcarbsModelFitter.Fit fit = EcarbsModelFitter.analyze(f.build(), rules, false);

        assertThat(fit.carbOnlyMeals()).isEqualTo(6);
        assertThat(fit.carbOnlyRatio()).isEqualTo(1.2);
        assertThat(fit.meals()).isEqualTo(6);
        // (57 − 40 × 1.2) / 30 = 0.3
        assertThat(fit.bands()).filteredOn(b -> b.group()
                                                 .equals("2-4 WBT"))
                               .singleElement()
                               .satisfies(b -> assertThat(b.medianObserved()).isCloseTo(0.3, within(0.01)));
        assertThat(fit.confidence()).isEqualTo("za mało danych");
    }

    @Test
    void mealsLessThanFourHoursApartAreOneBlock() {
        ReportFixture f = new ReportFixture(LocalDate.of(2026, 12, 31), 40).glucose(t -> 120);
        LocalDate day = LocalDate.of(2026, 12, 20);
        // 12:00 40 g + 2 WBT, 14:00 20 g + 2 WBT; the loop needed 0.6 U (6 g) beyond the 60 g of carbs
        f.carbs(f.at(day, 12, 0), 40, "• 1 sztuka kotlet")
         .bolus(f.at(day, 12, 0), 4)
         .extendedCarbs(f.at(day, 13, 0), 10, 240, "• 1 sztuka kotlet\n〰 eCarbs 50% z 2,0 WBT")
         .carbs(f.at(day, 14, 0), 20, "• 1 sztuka ser")
         .bolus(f.at(day, 14, 0), 2)
         .extendedCarbs(f.at(day, 15, 0), 12, 240, "• 1 sztuka ser\n〰 eCarbs 60% z 2,0 WBT")
         .smb(f.at(day, 16, 0), 0.6);

        EcarbsModelFitter.Fit fit = EcarbsModelFitter.analyze(f.build(), rules, false);

        assertThat(fit.meals()).isEqualTo(1);
        // (66 − 60) / 40 = 0.15; model: (0.5 + 0.5 + 0.1 × 1/3) / 2 = 0.517
        assertThat(fit.bands()).filteredOn(b -> b.group()
                                                 .equals("2-4 WBT"))
                               .singleElement()
                               .satisfies(b -> {
                                   assertThat(b.medianObserved()).isCloseTo(0.15, within(0.01));
                                   assertThat(b.medianModel()).isCloseTo(0.52, within(0.01));
                               });
    }

    @Test
    void solvesALinearSystem() {
        double[] x = EcarbsModelFitter.gauss(new double[][]{{2, 1, 0}, {1, 3, 1}, {0, 1, 4}}, new double[]{3, 5, 5});

        assertThat(x).containsExactly(new double[]{1, 1, 1}, within(1e-9));
    }
}
