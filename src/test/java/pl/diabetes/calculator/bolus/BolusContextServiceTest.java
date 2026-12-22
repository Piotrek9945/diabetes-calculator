package pl.diabetes.calculator.bolus;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.client.NightscoutReadClient;
import pl.diabetes.calculator.model.nightscout.response.GlucoseEntry;
import pl.diabetes.calculator.report.ReportProperties;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BolusContextServiceTest {

    private static final long MIN = 60_000L;
    private static final long NOW = 1_000_000_000_000L;

    private static GlucoseEntry sgv(long minutesAgo, int value) {
        return new GlucoseEntry(NOW - minutesAgo * MIN, value, "sgv");
    }

    private static pl.diabetes.calculator.model.nightscout.response.Treatment treatment(String type, Double insulin) {
        pl.diabetes.calculator.model.nightscout.response.Treatment t =
                new pl.diabetes.calculator.model.nightscout.response.Treatment();
        t.setEventType("Correction Bolus");
        t.setDate(NOW - 10 * MIN);
        t.setInsulin(insulin);
        t.setType(type);
        return t;
    }

    @Test
    void foodsWhoseCarbsDidNotReachNightscoutCountAtAgeZero() {
        InsulinBalance read = new InsulinBalance(1.0, 10, 2.0, null);
        pl.diabetes.calculator.model.nightscout.response.FoodItem item =
                new pl.diabetes.calculator.model.nightscout.response.FoodItem();
        item.set_id("1");
        item.setName("chleb");
        item.setPortion(1);
        item.setUnit("szt");
        item.setCarbs(20.0);
        var sent = new pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult(
                new pl.diabetes.calculator.model.FoodQueryResult(pl.diabetes.calculator.model.CountModifier.NORMAL, 1.0,
                                                                 item, false));
        var unsent = new pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult(
                new pl.diabetes.calculator.model.FoodQueryResult(pl.diabetes.calculator.model.CountModifier.NORMAL, 1.0,
                                                                 item, false));
        sent.setNightscoutCarbId("ww-1");

        InsulinBalance b = BolusContextService.withUnsent(read, List.of(), List.of(sent, unsent), 10);

        assertThat(b.carbNeed()).isEqualTo(3.0);
        assertThat(b.carbs()).isEqualTo(30.0);
        assertThat(b.bolusIob()).isEqualTo(2.0);
    }

    /** Review I-2: the write timed out after Nightscout stored the entry; it must not count twice. */
    @Test
    void aFoodWhoseEntryIsInNightscoutDespiteNoIdentifierCountsOnce() {
        InsulinBalance read = new InsulinBalance(2.0, 20, 0, null);
        pl.diabetes.calculator.model.nightscout.response.FoodItem item =
                new pl.diabetes.calculator.model.nightscout.response.FoodItem();
        item.set_id("1");
        item.setName("chleb");
        item.setPortion(1);
        item.setUnit("szt");
        item.setCarbs(20.0);
        var food = new pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult(
                new pl.diabetes.calculator.model.FoodQueryResult(pl.diabetes.calculator.model.CountModifier.NORMAL, 1.0,
                                                                 item, false));
        var entry = new pl.diabetes.calculator.model.nightscout.response.Treatment();
        entry.setEventType("Meal Bolus");
        entry.setDate(food.getAddedAt().plusMillis(200).toEpochMilli());
        entry.setCarbs(20.0);
        entry.setDuration(0.0);
        entry.setNotes(food.getNightscoutFoodCompositionNote(false));

        InsulinBalance b = BolusContextService.withUnsent(read, List.of(entry), List.of(food), 10);

        assertThat(b.carbNeed()).isEqualTo(2.0);
    }

    @Test
    void newestReadingAndItsChangeOverFifteenMinutes() {
        Integer[] g = BolusContextService.glucose(List.of(sgv(2, 150), sgv(17, 132), sgv(7, 140), sgv(12, 136)), NOW,
                                                  12);

        assertThat(g).containsExactly(150, 18);
    }

    @Test
    void readingTimeIsThatOfTheNewestValidReading() {
        assertThat(BolusContextService.readingAt(List.of(sgv(7, 140), sgv(2, 150), new GlucoseEntry(NOW, 0, "sgv"))))
                .isEqualTo(java.time.Instant.ofEpochMilli(NOW - 2 * MIN));
        assertThat(BolusContextService.readingAt(List.of())).isNull();
    }

    @Test
    void oldReadingsAreNotUsedAndNoChangeWithoutAReadingFifteenMinutesBefore() {
        assertThat(BolusContextService.glucose(List.of(sgv(20, 150)), NOW, 12)).containsExactly(null, null);
        assertThat(BolusContextService.glucose(List.of(sgv(1, 150), sgv(5, 140)), NOW, 12)).containsExactly(150, null);
    }

    @Test
    void newestLoopRunGivesIobCobIsfAndTarget() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        var older = mapper.readTree("""
                {"date": %d, "openaps": {"suggested": {"timestamp": "2001-09-09T01:36:40Z", "COB": 30, "targetBG": 100,
                 "variable_sens": 40, "reason": "COB: 30"}, "iob": {"iob": 2.0}}}""".formatted(NOW - 10 * MIN));
        var newer = mapper.readTree("""
                {"date": %d, "openaps": {"suggested": {"timestamp": "2001-09-09T01:41:40Z", "COB": 25, "targetBG": 110,
                 "variable_sens": 45, "isfMgdlForCarbs": 60, "reason": "COB: 25"}, "iob": {"iob": 1.5}}}""".formatted(NOW - 5 * MIN));
        NightscoutReadClient ns = mock(NightscoutReadClient.class);
        when(ns.getEntries(any(), any())).thenReturn(List.of(sgv(1, 120)));
        when(ns.getDeviceStatuses(any(), any(), anyString())).thenReturn(List.of(older, newer));
        when(ns.getProfiles()).thenReturn(List.of());
        when(ns.getTreatments(any(), any(), anyString())).thenReturn(List.of());

        StepsService steps = mock(StepsService.class);
        when(steps.stepsLastHour(any())).thenReturn(2500);

        BolusContext c = new BolusContextService(ns, new MealBolusProperties(), steps, new ReportProperties(), new pl.diabetes.calculator.config.MealBolusReminderProperties())
                .load(Instant.ofEpochMilli(NOW));

        assertThat(c.stepsLastHour()).isEqualTo(2500);
        assertThat(c.bg()).isEqualTo(120);
        assertThat(c.iob()).isEqualTo(1.5);
        assertThat(c.cob()).isEqualTo(25.0);
        assertThat(c.isf()).isEqualTo(45.0);
        assertThat(c.averageIsf()).isEqualTo(60.0);
        assertThat(c.targetBg()).isEqualTo(110.0);
        assertThat(c.carbRatio()).isNull();
        assertThat(c.missing()).containsExactly("profil");
    }

    /** No insulin in the Profile Switch (peak, DIA): no guessed curve, so no balance and "insulina" is named. */
    @Test
    void aProfileWithoutItsInsulinGivesNoBalance() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        pl.diabetes.calculator.model.nightscout.response.ProfileResponse profile =
                new pl.diabetes.calculator.model.nightscout.response.ProfileResponse();
        profile.setDefaultProfile("P");
        profile.setDate(new java.sql.Timestamp(NOW - 60 * MIN));
        profile.setStore(mapper.readTree("""
                {"P": {"dia": 7, "carbratio": [{"time": "00:00", "value": 10}], "sens": [{"time": "00:00", "value": 40}],
                 "target_low": [{"time": "00:00", "value": 100}], "target_high": [{"time": "00:00", "value": 100}]}}"""));
        NightscoutReadClient ns = mock(NightscoutReadClient.class);
        when(ns.getEntries(any(), any())).thenReturn(List.of(sgv(1, 120)));
        when(ns.getDeviceStatuses(any(), any(), anyString())).thenReturn(List.of());
        when(ns.getProfiles()).thenReturn(List.of(profile));
        when(ns.getTreatments(any(), any(), anyString())).thenReturn(List.of());
        when(ns.getTreatments(any(), any())).thenReturn(List.of());
        StepsService steps = mock(StepsService.class);
        when(steps.stepsLastHour(any())).thenReturn(0);

        BolusContext c = new BolusContextService(ns, new MealBolusProperties(), steps, new ReportProperties(),
                                                 new pl.diabetes.calculator.config.MealBolusReminderProperties())
                .load(Instant.ofEpochMilli(NOW));

        assertThat(c.carbRatio()).isEqualTo(10.0);
        assertThat(c.missing()).contains("insulina");
        assertThat(c.balance()).isNull();
    }

    @Test
    void failuresAreNamedNotThrown() {
        NightscoutReadClient ns = mock(NightscoutReadClient.class);
        when(ns.getEntries(any(), any())).thenThrow(new RuntimeException("down"));
        when(ns.getDeviceStatuses(any(), any(), anyString())).thenThrow(new RuntimeException("down"));
        when(ns.getProfiles()).thenThrow(new RuntimeException("down"));
        when(ns.getTreatments(any(), any())).thenThrow(new RuntimeException("down"));

        StepsService steps = mock(StepsService.class);
        when(steps.stepsLastHour(any())).thenReturn(null);

        BolusContext c = new BolusContextService(ns, new MealBolusProperties(), steps, new ReportProperties(), new pl.diabetes.calculator.config.MealBolusReminderProperties())
                .load(Instant.ofEpochMilli(NOW));

        assertThat(c.missing()).containsExactly("profil", "CGM", "pętla", "kroki"); // no insulin, no treatments read
        assertThat(c.balance()).isNull();
    }
}
