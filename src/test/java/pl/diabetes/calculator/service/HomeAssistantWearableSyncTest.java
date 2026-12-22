package pl.diabetes.calculator.service;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.client.HomeAssistantReadClient.State;
import pl.diabetes.calculator.controller.WearableDailyController.WearableDay;
import pl.diabetes.calculator.model.WearableHour;
import pl.diabetes.calculator.model.entity.WearableDaily;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class HomeAssistantWearableSyncTest {

    private static final ZoneId ZONE = ZoneId.of("Europe/Warsaw");
    private static final LocalDate DAY = LocalDate.of(2026, 12, 13);
    private static final String P = "sensor.phone_";

    private static State at(int hour, int minute, String value) {
        return new State(ZonedDateTime.of(DAY, LocalTime.of(hour, minute), ZONE)
                                      .toInstant(), value);
    }

    private static State changedBefore(int hour, String value) {
        State s = at(hour, 0, value);
        return new State(s.time(), value, s.time()
                                           .minusSeconds(3 * 86_400));
    }

    private final Map<String, List<State>> history = Map.of(
            P + "daily_steps", List.of(at(0, 0, "9100"), at(0, 10, "40"), at(8, 30, "1040"), at(8, 50, "2540"),
                                       at(23, 50, "8000")),
            P + "heart_rate", List.of(at(8, 10, "70"), at(8, 40, "90"), at(23, 0, "60")),
            P + "daily_distance", List.of(at(23, 50, "6123.4")),
            P + "sleep_end", List.of(at(0, 0, "2026-12-12T06:30:00+00:00"), at(9, 0, "2026-12-13T06:50:00+00:00"),
                                     at(16, 0, "2026-12-13T15:40:00+00:00")),
            P + "sleep_start", List.of(at(9, 0, "2026-12-12T22:10:00+00:00"), at(16, 0, "2026-12-13T14:50:00+00:00")),
            P + "sleep_duration", List.of(at(9, 0, "520"), at(16, 0, "50")),
            P + "deep_sleep_duration", List.of(at(9, 0, "90")),
            P + "light_sleep_duration", List.of(at(9, 0, "300")),
            P + "rem_sleep_duration", List.of(at(9, 0, "100"), at(16, 0, "10")),
            P + "body_fat", List.of(changedBefore(9, "30.9")));

    @Test
    void dayFromTheSensorsHistory() {
        WearableDay d = HomeAssistantWearableSync.compute(DAY, ZONE, history, P);

        assertThat(d.steps()).isEqualTo(8000);
        assertThat(d.distanceKm()).isEqualTo(6.123);
        assertThat(d.avgHeartRate()).isEqualTo(73);
        assertThat(d.hours()).contains(new WearableHour(0, 40, null, null, null),
                                       new WearableHour(8, 2500, 80, 70, 90),
                                       new WearableHour(23, 5460, 60, 60, 60));
        // the night ending 07:50 local; the nap ending 16:40 is after the 14:00 cut-off
        assertThat(d.sleepEnd()).isEqualTo(LocalTime.of(7, 50));
        assertThat(d.sleepStart()).isEqualTo(LocalTime.of(23, 10));
        assertThat(d.sleepMinutes()).isEqualTo(490);
        assertThat(d.remSleepMinutes()).isEqualTo(100);
        assertThat(d.bodyFatPct()).as("measured days ago, not this day").isNull();
    }

    @Test
    void fillsOnlyEmptyFieldsSoThePhoneAppWins() {
        WearableDaily row = new WearableDaily();
        row.setSteps(8200);
        row.setSleepScore(80);

        List<String> filled = HomeAssistantWearableSync.fill(row, HomeAssistantWearableSync.compute(DAY, ZONE,
                                                                                                    history, P));

        assertThat(row.getSteps()).isEqualTo(8200);
        assertThat(row.getSleepMinutes()).isEqualTo(490);
        assertThat(filled).doesNotContain("steps")
                          .contains("sleepMinutes", "hours", "distanceKm");
    }

    @Test
    void onlyAChangedValueIsAMeasurementOfTheDay() {
        Map<String, List<State>> h = Map.of(P + "body_fat", List.of(at(0, 0, "unavailable"), at(14, 12, "30.9")),
                                            P + "resting_heart_rate", List.of(changedBefore(0, "60"),
                                                                              at(7, 0, "58")));

        WearableDay d = HomeAssistantWearableSync.compute(DAY, ZONE, h, P);

        assertThat(d.bodyFatPct()).as("sensor appeared, no new measurement").isNull();
        assertThat(d.restingHeartRate()).isEqualTo(58);
    }
}
