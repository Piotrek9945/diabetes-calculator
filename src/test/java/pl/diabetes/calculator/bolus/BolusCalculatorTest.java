package pl.diabetes.calculator.bolus;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The dose as a balance (AD-20): carb need × fraction + correction + trend − (bolus IOB + basal IOB). */
class BolusCalculatorTest {

    private final MealBolusProperties p = new MealBolusProperties();

    /** IC 10, ISF 50, target 100, 100% profile; carb need {@code grams / 10} U, bolus IOB, basal IOB. */
    private static BolusContext context(Integer bg, Double delta15, double grams, double bolusIob, Double basalIob) {
        return new BolusContext(Instant.EPOCH, bg, delta15, 0.0, 0.0, 50.0, 100.0, 10.0, 100, List.of())
                .withBalance(new InsulinBalance(grams / 10, grams, bolusIob, null), basalIob);
    }

    private static BolusContext context(Integer bg, Double delta15) {
        return context(bg, delta15, 60, 0, 0.0);
    }

    private static String f(double value) {
        return BolusCalculator.format(value);
    }

    @Test
    void atTargetFlatAndNoInsulinOnBoardItIsTheMealFraction() {
        BolusProposal b = BolusCalculator.propose(context(100, 0.0), p, "obiad", 60);

        assertThat(b.fullMealDose()).isEqualTo(6.0);
        assertThat(b.mealPart()).isEqualTo(5.4);
        assertThat(b.proposedDose()).isEqualTo(5.4);
    }

    @Test
    void highAndRisingAddsCorrectionAndTrend() {
        // correction (180 − 100) / 50 = 1.6; trend +15/15 min → +30 in 30 min / 50 = 0.6
        BolusProposal b = BolusCalculator.propose(context(180, 15.0), p, "obiad", 60);

        assertThat(b.correction()).isEqualTo(1.6);
        assertThat(b.trend()).isEqualTo(0.6);
        assertThat(b.proposedDose()).isEqualTo(7.6);
    }

    /**
     * 14.12.2026 20:39: 37 g (IC 5.6 → 6.6 U), BG 156 falling 26/15 min, 5.2 U on board before and the 1.3 U bolus
     * the reply asked for, given 20 s before the food by the pump clock: nothing is missing, so no reminder.
     */
    @Test
    void aMealBolusedAsTheReplyAskedNetsToNothing() {
        BolusContext c = new BolusContext(Instant.EPOCH, 156, -26.0, 5.2, 0.0, 33.0, 100.0, 5.6, 100, List.of())
                .withBalance(new InsulinBalance(6.6, 37, 6.5, null), 0.0);

        BolusProposal b = BolusCalculator.propose(c, p, "kolacja", 0);

        assertThat(b.proposedDose()).isLessThan(0.5);
    }

    @Test
    void everyBolusAndSmbOnBoardIsTakenOff() {
        BolusProposal b = BolusCalculator.propose(context(100, 0.0, 60, 2.0, 0.5), p, "obiad", 60);

        assertThat(b.iobPart()).isEqualTo(2.5);
        assertThat(b.proposedDose()).isEqualTo(2.9);
        assertThat(BolusCalculator.line(b)).contains("× 90% − IOB " + f(2.5));
    }

    @Test
    void aNegativeBasalIobNeverRaisesTheDose() {
        BolusProposal zero = BolusCalculator.propose(context(120, 0.0, 60, 1.0, 0.0), p, "obiad", 60);
        BolusProposal negative = BolusCalculator.propose(context(120, 0.0, 60, 1.0, -1.5), p, "obiad", 60);

        assertThat(negative.proposedDose()).isEqualTo(zero.proposedDose());
    }

    @Test
    void trendIsCapped() {
        BolusProposal b = BolusCalculator.propose(context(180, 60.0), p, "obiad", 60);

        assertThat(b.trend()).isEqualTo(1.2); // 60 mg/dl / 50
    }

    @Test
    void noBolusBelowEightyOrWhenPredictedLow() {
        BolusProposal low = BolusCalculator.propose(context(78, 0.0), p, "obiad", 60);
        // 100 − 2 × 18 = 64 predicted in 30 min
        BolusProposal falling = BolusCalculator.propose(context(100, -18.0), p, "obiad", 60);

        assertThat(low.proposedDose()).isZero();
        assertThat(falling.proposedDose()).isZero();
        assertThat(falling.noBolusNow()).isTrue();
        assertThat(BolusCalculator.line(falling)).contains(f(0) + " IU – BG 100 i spada: najpierw zjedz");
    }

    @Test
    void lowishAndFallingIsReduced() {
        // 95 − 2 × 5 = 85 predicted: allowed, but × 0.7
        BolusProposal b = BolusCalculator.propose(context(95, -5.0), p, "obiad", 60);

        assertThat(b.safetyFactor()).isEqualTo(0.7);
        assertThat(b.proposedDose()).isLessThan(b.mealPart());
    }

    @Test
    void neverAboveTheCapOfTheCarbNeedNorBelowZero() {
        BolusProposal high = BolusCalculator.propose(context(350, 20.0, 20, 0, 0.0), p, "obiad", 20);
        BolusProposal iob = BolusCalculator.propose(context(110, 0.0, 20, 10, 0.0), p, "obiad", 20);

        assertThat(high.proposedDose()).isEqualTo(2.6); // 2 U × 1.3
        assertThat(iob.proposedDose()).isZero();
    }

    @Test
    void withoutTheTreatmentsOnlyTheRequestsCarbsCountAndTheLoopsIobIsTakenOff() {
        BolusContext c = new BolusContext(Instant.EPOCH, 100, 0.0, 2.0, 0.0, 50.0, 100.0, 10.0, 100,
                                          List.of("zabiegi"));

        BolusProposal b = BolusCalculator.propose(c, p, "obiad", 60);

        assertThat(b.mealPart()).isEqualTo(5.4);
        assertThat(b.iobPart()).isEqualTo(2.0);
        assertThat(b.proposedDose()).isEqualTo(3.4);
        assertThat(BolusCalculator.line(b)).contains("brak: zabiegi");
    }

    @Test
    void withoutTheTreatmentsAndWithoutALoopRunThereIsNoDose() {
        BolusContext c = new BolusContext(Instant.EPOCH, 100, 0.0, null, null, 50.0, 100.0, 10.0, 100,
                                          List.of("pętla", "zabiegi"));

        assertThat(BolusCalculator.propose(c, p, "obiad", 60)).isNull();
    }

    @Test
    void withoutIcThereIsNoDose() {
        BolusContext c = new BolusContext(Instant.EPOCH, 100, 0.0, 0.0, 0.0, 50.0, 100.0, null, null,
                                          List.of("profil"));

        assertThat(BolusCalculator.propose(c, p, "obiad", 60)).isNull();
    }

    @Test
    void theLineShowsTheTermsAndInputs() {
        BolusProposal b = BolusCalculator.propose(context(180, 15.0, 60, 1.0, 0.0), p, "obiad", 60);

        assertThat(BolusCalculator.line(b)).isEqualTo(
                "🧪 Sposób obliczenia: %s IU = węglowodany %s × 90%% + korekta %s + trend %s − IOB %s (BG 180 (+15/15 min))"
                .formatted(f(6.6), f(6.0), f(1.6), f(0.6), f(1.0)));
    }

    @Test
    void carbsInActionBeyondTheRequestAreNamed() {
        BolusProposal b = BolusCalculator.propose(context(100, 0.0, 80, 2.0, 0.0), p, "obiad", 20);

        assertThat(BolusCalculator.line(b)).contains("węglowodany w działaniu 80 g");
    }

    /** The carbs left out as a hypo treatment are named, so a meal taken for one is seen at once. */
    @Test
    void carbsLeftOutAsAHypoTreatmentAreNamed() {
        BolusContext c = new BolusContext(Instant.EPOCH, 87, 8.0, 0.0, 0.0, 50.0, 100.0, 10.0, 100, List.of())
                .withBalance(new InsulinBalance(2.8, 28, 0, null, List.of("12 g 2 garści orzeszki ziemne Felix")),
                             0.0);

        BolusProposal b = BolusCalculator.propose(c, p, "obiad", 28);

        assertThat(BolusCalculator.line(b)).contains("pominięte jako leczenie hipo: 12 g 2 garści orzeszki ziemne Felix");
    }

    @Test
    void fractionsPerWindow() {
        p.setFractionBreakfast(1.0);
        p.setFractionLate(0.8);

        assertThat(p.fractionFor("śniadanie")).isEqualTo(1.0);
        assertThat(p.fractionFor("obiad")).isEqualTo(0.9);
        assertThat(p.fractionFor("późno")).isEqualTo(0.8);
    }

    private static BolusContext withSteps(Integer steps, double target) {
        return new BolusContext(Instant.EPOCH, 100, 0.0, 0.0, 0.0, 50.0, target, 10.0, 100, List.of(), steps)
                .withBalance(new InsulinBalance(6, 60, 0, null), 0.0);
    }

    @Test
    void stepsOfTheLastHourLowerTheMealPart() {
        BolusProposal few = BolusCalculator.propose(withSteps(1500, 100), p, "obiad", 60);
        BolusProposal walk = BolusCalculator.propose(withSteps(2300, 100), p, "obiad", 60);
        BolusProposal hike = BolusCalculator.propose(withSteps(5000, 100), p, "obiad", 60);

        assertThat(few.proposedDose()).isEqualTo(5.4);
        assertThat(walk.activityFactor()).isEqualTo(0.9);
        assertThat(walk.proposedDose()).isEqualTo(4.9);
        assertThat(hike.proposedDose()).isEqualTo(4.3);
        assertThat(BolusCalculator.line(walk)).isEqualTo(
                "🧪 Sposób obliczenia: " + f(4.9) + " IU = węglowodany " + f(6.0)
                + " × 90% × ruch 90% (BG 100 (0/15 min), 2300 kroków/h)");
    }

    @Test
    void activityTempTargetMeansNoSecondReduction() {
        BolusProposal b = BolusCalculator.propose(withSteps(5000, 160), p, "obiad", 60);

        assertThat(b.activityFactor()).isEqualTo(1.0);
    }

    private static BolusContext withAverageIsf(Integer bg, Double delta15, double isf, Double averageIsf) {
        return new BolusContext(Instant.EPOCH, bg, delta15, 0.0, 0.0, isf, 100.0, 10.0, 100, List.of(), null,
                                averageIsf).withBalance(new InsulinBalance(6, 60, 0, null), 0.0);
    }

    @Test
    void correctionAndTrendUseTheAverageIsfNotTheNewestDynamicOne() {
        // Dynamic ISF 20 at high BG, 24 h average 40: correction (180 − 100) / 40 = 2.0, trend 30 / 40 = 0.75
        BolusProposal b = BolusCalculator.propose(withAverageIsf(180, 15.0, 20.0, 40.0), p, "obiad", 60);

        assertThat(b.correctionIsf()).isEqualTo(40.0);
        assertThat(b.correction()).isEqualTo(2.0);
        assertThat(b.trend()).isEqualTo(0.8);
        assertThat(BolusCalculator.line(b)).contains("ISF 40 (średnia 24 h)");
    }

    @Test
    void withoutTheAverageOrWhenSwitchedOffTheNewestIsfIsUsed() {
        BolusProposal none = BolusCalculator.propose(withAverageIsf(180, 0.0, 20.0, null), p, "obiad", 60);
        MealBolusProperties off = new MealBolusProperties();
        off.setAverageIsfForCorrection(false);
        BolusProposal switchedOff = BolusCalculator.propose(withAverageIsf(180, 0.0, 20.0, 40.0), off, "obiad", 60);

        assertThat(none.correction()).isEqualTo(4.0);
        assertThat(switchedOff.correction()).isEqualTo(4.0);
        assertThat(BolusCalculator.line(none)).doesNotContain("średnia 24 h");
    }
}
