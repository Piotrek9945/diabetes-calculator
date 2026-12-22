package pl.diabetes.calculator.controller;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import pl.diabetes.calculator.bolus.MealBolusService;
import pl.diabetes.calculator.bolus.MealsSinceBolus;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class BolusControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-15T18:00:00Z");

    private final MealBolusService mealBolusService = mock(MealBolusService.class);
    private final MealsSinceBolus mealsSinceBolus = mock(MealsSinceBolus.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
            new BolusController(mealBolusService, mealsSinceBolus, Clock.fixed(NOW, ZoneOffset.UTC))).build();

    @Test
    void noProposalIsUnavailableAndNothingIsLogged() throws Exception {
        when(mealBolusService.propose()).thenReturn(null);
        when(mealsSinceBolus.minDose()).thenReturn(0.5);

        mvc.perform(get("/bolus/now"))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.state").value("UNAVAILABLE"))
           .andExpect(jsonPath("$.computedAt").value(NOW.toEpochMilli()));

        verify(mealBolusService, never()).proposeAndLog(any());
    }
}
