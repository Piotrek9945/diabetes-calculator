package pl.diabetes.calculator.bolus;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import pl.diabetes.calculator.config.SnackSignalProperties;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The bolus after a snack signal: safe when only half of the approximate grams was eaten (docs §8.5, AD-26). */
class BolusOfferTest {

    private final MealBolusProperties bolus = new MealBolusProperties();
    private final SnackSignalProperties snack = new SnackSignalProperties();

    /** IC 5.6, ISF 22, target 95 (the owner's profile on 22.12.2026). */
    private BolusOffer dose(Integer bg, Double delta15, double carbs, double signalGrams, double iob,
                           List<String> missing) {
        BolusContext c = new BolusContext(Instant.EPOCH, bg, delta15, 0.0, 0.0, 22.0, 95.0, 5.6, 100, missing)
                .withBalance(new InsulinBalance(carbs / 5.6, carbs, iob, null), 0.0);
        return BolusOffer.of(BolusCalculator.propose(c, bolus, "obiad", 0), bolus, snack, signalGrams);
    }

    @ParameterizedTest
    @CsvSource({"10,85,1.1", "15,85,1.6", "20,85,2.0", "5,95,0.8", "10,95,1.6", "15,95,2.0", "20,95,2.5",
                "5,140,1.2", "10,140,2.3", "15,140,3.5", "20,140,4.5"})
    void theDoseIsSafeWhenOnlyHalfIsEaten(double grams, int bg, double expected) {
        BolusOffer d = dose(bg, 0.0, grams, grams, 0, List.of());

        assertThat(d.state()).isEqualTo(BolusOffer.State.OK);
        assertThat(d.dose()).isEqualTo(expected);
        assertThat(d.message()).isNull();
        assertThat(bg + grams / 2 / 5.6 * 22 - d.dose() * 22).isGreaterThanOrEqualTo(78); // 0.05 U of rounding
    }

    @Test
    void aSmallDoseIsLeftToTheLoop() {
        BolusOffer d = dose(85, 0.0, 5, 5, 0, List.of());

        assertThat(d.state()).isEqualTo(BolusOffer.State.NONE);
        assertThat(d.dose()).isLessThan(0.5);
    }

    @Test
    void insulinOnBoardIsTakenOff() {
        assertThat(dose(95, 0.0, 15, 15, 1.0, List.of()).dose()).isEqualTo(1.0);
    }

    @Test
    void aSecondSignalMakesBothUncertain() {
        // 15 g given 2.0 U, then 15 g more: half of 30 g + (95 - 80) / 22 - 2.0
        assertThat(dose(95, 0.0, 30, 30, 2.0, List.of()).dose()).isEqualTo(1.4);
    }

    @Test
    void aFallLowersTheSafeDoseButARiseDoesNotRaiseIt() {
        assertThat(dose(110, -5.0, 20, 20, 0, List.of()).dose()).isEqualTo(2.7);
        assertThat(dose(95, 10.0, 15, 15, 0, List.of()).dose()).isEqualTo(2.0);
    }

    @Test
    void lowGlucoseBlocksTheBolus() {
        BolusOffer d = dose(75, 0.0, 15, 15, 0, List.of());

        assertThat(d.state()).isEqualTo(BolusOffer.State.BLOCKED);
        assertThat(d.dose()).isNull();
        assertThat(d.message()).contains("BG 75");
    }

    @Test
    void missingDataGiveNoDoseButMissingStepsDo() {
        BolusOffer noCgm = dose(null, null, 15, 15, 0, List.of("CGM"));
        assertThat(noCgm.state()).isEqualTo(BolusOffer.State.UNAVAILABLE);
        assertThat(noCgm.message()).isEqualTo("Brak danych: CGM");
        assertThat(dose(95, 0.0, 15, 15, 0, List.of("pętla")).state()).isEqualTo(BolusOffer.State.UNAVAILABLE);
        assertThat(dose(95, 0.0, 15, 15, 0, List.of("kroki")).state()).isEqualTo(BolusOffer.State.OK);
        assertThat(BolusOffer.of(null, bolus, snack, 15).state()).isEqualTo(BolusOffer.State.UNAVAILABLE);
    }

    @Test
    void withoutSignalsItIsTheUsualDose() {
        // 60 g: 10.7 × 0.9 + 10 / 15 min rising: 20 / 22
        BolusOffer d = dose(95, 10.0, 60, 0, 0, List.of());

        assertThat(d.dose()).isEqualTo(10.6);
        assertThat(d.message()).isNull();
    }

    @Test
    void namesAnEarlierMealTheDoseCovers() {
        assertThat(dose(120, 0.0, 60, 10, 0, List.of()).message()).contains("60 g w działaniu");
    }
}
