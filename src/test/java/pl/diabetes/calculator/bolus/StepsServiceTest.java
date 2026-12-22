package pl.diabetes.calculator.bolus;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.client.HomeAssistantReadClient;
import pl.diabetes.calculator.client.HomeAssistantReadClient.State;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StepsServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-12T13:00:00Z");

    private static State at(int minutesAgo, String value) {
        return new State(NOW.minusSeconds(minutesAgo * 60L), value);
    }

    @Test
    void stepsAreTheIncreaseOfTheDailyTotalSinceAnHourAgo() {
        List<State> history = List.of(at(70, "3000"), at(45, "3800"), at(20, "unavailable"), at(10, "5200"));

        assertThat(StepsService.steps(history, at(2, "5400"), NOW)).isEqualTo(2400);
    }

    @Test
    void midnightResetCountsTheNewTotalFromZero() {
        List<State> history = List.of(at(70, "9000"), at(40, "9500"), at(20, "300"));

        assertThat(StepsService.steps(history, at(1, "700"), NOW)).isEqualTo(1200);
    }

    @Test
    void noValueBeforeTheHourGivesNull() {
        assertThat(StepsService.steps(List.of(at(30, "100")), at(1, "500"), NOW)).isNull();
    }

    @Test
    void staleSensorGivesNull() {
        HomeAssistantReadClient ha = mock(HomeAssistantReadClient.class);
        when(ha.isConfigured()).thenReturn(true);
        when(ha.state(any())).thenReturn(new State(Instant.now()
                                                          .minusSeconds(3600), "5000"));

        assertThat(new StepsService(ha, new MealBolusProperties()).stepsLastHour(Instant.now())).isNull();
    }

    @Test
    void readsHistoryOfAFreshSensor() {
        HomeAssistantReadClient ha = mock(HomeAssistantReadClient.class);
        when(ha.isConfigured()).thenReturn(true);
        when(ha.state(any())).thenReturn(at(5, "4000"));
        when(ha.history(org.mockito.ArgumentMatchers.anyString(), any(), any())).thenReturn(List.of(at(70, "1000"), at(5, "4000")));

        assertThat(new StepsService(ha, new MealBolusProperties()).stepsLastHour(NOW)).isEqualTo(3000);
    }
}
