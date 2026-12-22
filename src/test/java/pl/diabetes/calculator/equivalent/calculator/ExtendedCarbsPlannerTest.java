package pl.diabetes.calculator.equivalent.calculator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import pl.diabetes.calculator.config.WbtEcarbsProperties;
import pl.diabetes.calculator.equivalent.calculator.model.ExtendedCarbsPlan;
import pl.diabetes.calculator.equivalent.calculator.model.ProteinFatEquivalent;

import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class ExtendedCarbsPlannerTest {

    private final WbtEcarbsProperties properties = new WbtEcarbsProperties();
    private final ExtendedCarbsPlanner planner = new ExtendedCarbsPlanner(properties);

    /** A meal with enough carbs (no low-carb addition). */
    private Optional<ExtendedCarbsPlan> plan(double wbt) {
        return plan(wbt, 40);
    }

    private Optional<ExtendedCarbsPlan> plan(double wbt, double carbs) {
        return planner.plan(new ProteinFatEquivalent(wbt), carbs);
    }

    @ParameterizedTest
    @CsvSource({
            "1, 45, 180",
            "2, 50, 240",
            "3, 55, 300",
            "4, 60, 360",
            "6, 70, 360",
            "8, 70, 360"
    })
    void partOfTheWbtGrowsWithTheMealUpToTheLimitSpreadOverTwoHoursPlusOnePerWbt(double wbt, int percent,
                                                                                int minutes) {
        ExtendedCarbsPlan plan = plan(wbt).orElseThrow();

        assertThat(plan.percent()).isEqualTo(percent);
        assertThat(plan.grams()).isEqualTo((int) Math.round(wbt * percent / 10.0));
        assertThat(plan.durationMinutes()).isEqualTo(minutes);
        assertThat(plan.startDelay()).isEqualTo(Duration.ofMinutes(60));
        assertThat(plan.wbt()).isEqualTo(wbt);
    }

    @Test
    void mealWithFewCarbsGetsMore() {
        // 3 WBT: 0.5 + 0.05 + 0.1 × (1 − 5/30) = 0.633
        ExtendedCarbsPlan steak = plan(3, 5).orElseThrow();
        assertThat(steak.percent()).isEqualTo(63);
        assertThat(steak.grams()).isEqualTo(19);

        assertThat(plan(2, 0).orElseThrow()
                             .percent()).isEqualTo(60);
        assertThat(plan(2, 30).orElseThrow()
                              .percent()).isEqualTo(50);
    }

    @Test
    void factorStaysAboveTheMinimum() {
        properties.setPerWbt(0.3);

        assertThat(plan(1).orElseThrow()
                          .percent()).isEqualTo(30);
    }

    @Test
    void noteLineCarriesTheFullWbt() {
        ExtendedCarbsPlan plan = plan(4.1, 5).orElseThrow();

        // 0.5 + 0.05 × 2.1 + 0.1 × (1 − 5/30) = 0.688
        assertThat(plan.noteLine()).isEqualTo("〰 eCarbs 69% z 4,1 WBT");
        assertThat(ExtendedCarbsPlan.wbtFromNote("• 1 sztuka pizza\n" + plan.noteLine())).hasValue(4.1);
        assertThat(ExtendedCarbsPlan.wbtFromNote("• 1 sztuka pizza")).isEmpty();
        assertThat(ExtendedCarbsPlan.isNoteLine(plan.noteLine())).isTrue();
    }

    @Test
    void noExtendedCarbsBelowOneWbt() {
        assertThat(plan(0.99)).isEmpty();
        assertThat(plan(0)).isEmpty();
    }

    @Test
    void factorZeroSendsNothing() {
        properties.setFactor(0);

        assertThat(plan(5)).isEmpty();
    }

    @Test
    void fullFactorSendsTenGramsPerWbt() {
        properties.setFactor(1.0);
        properties.setMaxFactor(1.0);

        assertThat(plan(2).orElseThrow()
                          .grams()).isEqualTo(20);
    }
}
