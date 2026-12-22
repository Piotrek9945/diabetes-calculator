package pl.diabetes.calculator.bolus;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.model.nightscout.response.GlucoseEntry;
import pl.diabetes.calculator.model.nightscout.response.Treatment;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** Carb need and bolus insulin on board on one curve: a meal bolused with its dose nets to ~0. */
class InsulinBalanceTest {

    private static final InsulinCurve FIASP = new InsulinCurve(55, 420);

    private static final Instant NOW = Instant.parse("2026-12-14T19:39:17Z");
    private static final double IC = 5.6;
    private static final List<String> IGNORED = List.of("tabletka z glukozą");

    private final List<Treatment> treatments = new ArrayList<>();
    private final List<GlucoseEntry> glucose = new ArrayList<>();

    private Treatment carbs(int minutesAgo, double grams, String eventType, String notes) {
        Treatment t = new Treatment();
        t.setEventType(eventType);
        t.setDate(NOW.minusSeconds(minutesAgo * 60L).toEpochMilli());
        t.setCarbs(grams);
        t.setDuration(0.0);
        t.setNotes(notes);
        treatments.add(t);
        return t;
    }

    private Treatment bolus(double minutesAgo, double units, boolean smb) {
        Treatment t = new Treatment();
        t.setEventType(smb ? "Correction Bolus" : "Meal Bolus");
        t.setDate(NOW.minusMillis(Math.round(minutesAgo * 60_000)).toEpochMilli());
        t.setInsulin(units);
        if (smb) {
            t.setType("SMB");
        }
        treatments.add(t);
        return t;
    }

    private InsulinBalance balance() {
        return InsulinBalance.of(treatments, glucose, IC, FIASP, IGNORED, NOW);
    }

    /** 14.12.2026 20:39: 37 g three minutes ago, 1.3 U bolus 20 s before it by the pump clock. */
    @Test
    void aMealAndItsBolusBothCountOnTheSameCurve() {
        carbs(3, 37, "Meal Bolus", "📷 koktajl chałwowy");
        bolus(3.3, 1.3, false);

        InsulinBalance b = balance();

        assertThat(b.carbNeed()).isCloseTo(37 / IC, within(0.05));
        assertThat(b.carbs()).isCloseTo(37, within(0.1));
        assertThat(b.bolusIob()).isCloseTo(1.3, within(0.01));
        assertThat(b.lastManualBolus()).isEqualTo(NOW.minusMillis(Math.round(3.3 * 60_000)));
    }

    @Test
    void olderCarbsCountByTheCurve() {
        carbs(120, 56, "Meal Bolus", "chleb");

        InsulinBalance b = balance();

        assertThat(b.carbNeed()).isCloseTo(10 * 0.3292, within(0.01));
        assertThat(b.carbs()).isCloseTo(56 * 0.3292, within(0.1));
    }

    @Test
    void hypoTreatmentsAndExtendedCarbsNeedNoInsulin() {
        carbs(10, 3, "Carb Correction", "tabletka z glukozą 3 gramy");
        carbs(10, 6, "Meal Bolus", "tabletka z glukozą");
        Treatment ecarbs = carbs(5, 20, "Meal Bolus", "〰 eCarbs 40% z 2 WBT");
        ecarbs.setDuration(180.0);
        Treatment invalid = carbs(5, 30, "Meal Bolus", "usunięty");
        invalid.setIsValid(false);

        assertThat(balance().carbNeed()).isZero();
    }

    /** AAPS uploads every carbs-only entry as Carb Correction, also a snack at 145 mg/dl (15.12.2026 11:14). */
    @Test
    void anAapsSnackIsAMealDespiteItsCarbCorrectionType() {
        glucose.add(new GlucoseEntry(NOW.minusSeconds(20 * 60).toEpochMilli(), 145, "sgv"));
        carbs(15, 10, "Carb Correction", "");

        assertThat(balance().carbNeed()).isCloseTo(10 / IC * FIASP.remaining(15), within(0.01));
    }

    @Test
    void carbsEatenWhileLowAreAHypoTreatment() {
        glucose.add(new GlucoseEntry(NOW.minusSeconds(40 * 60).toEpochMilli(), 72, "sgv"));
        carbs(20, 15, "Meal Bolus", "sok");   // 72 mg/dl 20 min before: hypo treatment
        carbs(5, 10, "Meal Bolus", "jabłko"); // the low was 35 min before: a meal

        assertThat(balance().carbNeed()).isCloseTo(10 / IC * FIASP.remaining(5), within(0.01));
    }

    /** Review I-1: a dinner eaten right after a low ("najpierw zjedz") is a meal, not a hypo treatment. */
    @Test
    void aRealMealEatenNearALowStillCounts() {
        glucose.add(new GlucoseEntry(NOW.minusSeconds(25 * 60).toEpochMilli(), 76, "sgv"));
        carbs(15, 70, "Meal Bolus", "obiad");

        assertThat(balance().carbNeed()).isCloseTo(70 / IC * FIASP.remaining(15), within(0.01));
    }

    private void reading(int minutesAgo, int sgv) {
        glucose.add(new GlucoseEntry(NOW.minusSeconds(minutesAgo * 60L).toEpochMilli(), sgv, "sgv"));
    }

    /**
     * 17.12.2026 16:02: the dinner (17 + 6 + 5 g, one entry per food) was eaten at 87 mg/dl and rising, 12 min after a
     * 78. The old rule (any reading below 80 from 30 min before) took each food for a hypo treatment, so the balance
     * gave 0 U and the loop needed 17.5 U of SMB. The peanuts eaten at 79 are still a hypo treatment.
     */
    @Test
    void aMealEatenAfterTheGlucoseRecoveredCountsDespiteALowShortlyBefore() {
        reading(17, 79);
        reading(12, 78);
        reading(7, 81);
        reading(2, 87);
        carbs(14, 12, "Meal Bolus", "2 garści orzeszki ziemne Felix");
        carbs(0, 17, "Meal Bolus", "111 g ziemniaki");
        carbs(0, 6, "Meal Bolus", "96 g kotlet mielony smażony");
        carbs(0, 5, "Meal Bolus", "78 g buraki");

        InsulinBalance b = balance();

        assertThat(b.carbs()).isCloseTo(28, within(0.01));
        assertThat(b.hypoTreatments()).containsExactly("12 g 2 garści orzeszki ziemne Felix");
    }

    /** CGM lags: carbs eaten at 85 and falling, with 74 five minutes later, treat the low. */
    @Test
    void carbsEatenJustBeforeTheCgmShowsTheLowAreAHypoTreatment() {
        reading(12, 85);
        carbs(8, 15, "Meal Bolus", "sok");
        reading(3, 74);

        assertThat(balance().carbNeed()).isZero();
    }

    /** Glucose tablets are named nowhere: they are a hypo treatment by name, nothing to check. */
    @Test
    void onlyTheEntriesTakenForAHypoTreatmentByGlucoseAreNamed() {
        reading(10, 65);
        carbs(8, 6, "Meal Bolus", "tabletka z glukozą");
        carbs(8, 10, "Carb Correction", null);
        carbs(400, 15, "Meal Bolus", "sok"); // all but absorbed, nothing to name
        reading(405, 60);

        assertThat(balance().hypoTreatments()).containsExactly("10 g AAPS");
    }

    @Test
    void smbCountInTheInsulinOnBoardButAreNoManualBolus() {
        bolus(60, 2.0, false);
        bolus(10, 0.7, true);

        InsulinBalance b = balance();

        assertThat(b.bolusIob()).isCloseTo(2.0 * 0.6879 + 0.7 * FIASP.remaining(10), within(0.01));
        assertThat(b.lastManualBolus()).isEqualTo(NOW.minusSeconds(3600));
    }

    @Test
    void noBolusNoTime() {
        assertThat(balance().lastManualBolus()).isNull();
        assertThat(balance().bolusIob()).isZero();
    }
}
