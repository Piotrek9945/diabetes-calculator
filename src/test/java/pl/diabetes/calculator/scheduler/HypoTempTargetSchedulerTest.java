package pl.diabetes.calculator.scheduler;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.client.HomeAssistantClient;
import pl.diabetes.calculator.client.NightscoutReadClient;
import pl.diabetes.calculator.client.NightscoutWriteClient;
import pl.diabetes.calculator.config.HypoTempTargetProperties;
import pl.diabetes.calculator.model.nightscout.response.Treatment;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.*;

class HypoTempTargetSchedulerTest {

    private static final Instant NOW = Instant.parse("2026-12-09T13:45:00Z");

    private final NightscoutReadClient readClient = mock(NightscoutReadClient.class);
    private final NightscoutWriteClient writeClient = mock(NightscoutWriteClient.class);
    private final HomeAssistantClient homeAssistant = mock(HomeAssistantClient.class);
    private final HypoTempTargetProperties properties = new HypoTempTargetProperties();
    private final List<Treatment> treatments = new ArrayList<>();
    private HypoTempTargetScheduler scheduler;

    @BeforeEach
    void setUp() {
        properties.setTriggerNotes(List.of("tabletka z glukozą"));
        scheduler = new HypoTempTargetScheduler(readClient, writeClient, homeAssistant, properties,
                                                Clock.fixed(NOW, ZoneId.of("Europe/Warsaw")));
        when(readClient.getTreatments(any(), any())).thenReturn(treatments);
    }

    @Test
    void startsHypoTargetAfterQuickWizardButton() {
        treatments.add(quickWizardCarbs(NOW.minusSeconds(40)));

        scheduler.check();

        verify(writeClient).addTemporaryTarget("Hypo", 160, 120);
        verifyNoInteractions(homeAssistant);
    }

    @Test
    void readsOnlyTheLookbackWindow() {
        scheduler.check();

        verify(readClient).getTreatments(NOW.minus(Duration.ofMinutes(11)), NOW);
    }

    @Test
    void matchesButtonNameIgnoringCase() {
        Treatment carbs = quickWizardCarbs(NOW.minusSeconds(40));
        carbs.setNotes("Tabletka Z Glukozą 3 gramy");
        treatments.add(carbs);

        scheduler.check();

        verify(writeClient).addTemporaryTarget("Hypo", 160, 120);
    }

    @Test
    void ignoresCarbsLoggedByThisBackend() {
        Treatment carbs = quickWizardCarbs(NOW.minusSeconds(40));
        carbs.setEventType("Meal Bolus");
        carbs.setApp("diabetes-calculator");
        treatments.add(carbs);

        scheduler.check();

        verifyNoInteractions(writeClient);
    }

    @Test
    void ignoresCarbsWithOtherOrNoNotes() {
        Treatment other = quickWizardCarbs(NOW.minusSeconds(40));
        other.setNotes("baton");
        Treatment empty = quickWizardCarbs(NOW.minusSeconds(30));
        empty.setNotes("");
        Treatment none = quickWizardCarbs(NOW.minusSeconds(20));
        none.setNotes(null);
        treatments.addAll(List.of(other, empty, none));

        scheduler.check();

        verifyNoInteractions(writeClient);
    }

    @Test
    void ignoresInvalidatedCarbs() {
        Treatment carbs = quickWizardCarbs(NOW.minusSeconds(40));
        carbs.setIsValid(false);
        treatments.add(carbs);

        scheduler.check();

        verifyNoInteractions(writeClient);
    }

    @Test
    void doesNothingWhenATargetWasSetAfterTheButton() {
        treatments.add(quickWizardCarbs(NOW.minusSeconds(60)));
        treatments.add(temporaryTarget(NOW.minusSeconds(30)));

        scheduler.check();

        verifyNoInteractions(writeClient);
    }

    @Test
    void targetSetTogetherWithCarbsCounts() {
        // the AAPS carbs dialog stores its Hypo target a few ms before the carbs
        treatments.add(temporaryTarget(NOW.minusSeconds(40)
                                          .minusMillis(35)));
        treatments.add(quickWizardCarbs(NOW.minusSeconds(40)));

        scheduler.check();

        verifyNoInteractions(writeClient);
    }

    @Test
    void targetFromBeforeTheButtonDoesNotCount() {
        treatments.add(temporaryTarget(NOW.minus(Duration.ofMinutes(9))));
        treatments.add(quickWizardCarbs(NOW.minusSeconds(40)));

        scheduler.check();

        verify(writeClient).addTemporaryTarget("Hypo", 160, 120);
    }

    @Test
    void doubleTapStartsOneTarget() {
        treatments.add(quickWizardCarbs(NOW.minusSeconds(42)));
        treatments.add(quickWizardCarbs(NOW.minusSeconds(40)));

        scheduler.check();

        verify(writeClient, times(1)).addTemporaryTarget(anyString(), anyInt(), anyInt());
    }

    @Test
    void ignoresCarbsOlderThanLookback() {
        treatments.add(quickWizardCarbs(NOW.minus(Duration.ofMinutes(11))));

        scheduler.check();

        verifyNoInteractions(writeClient);
    }

    @Test
    void disabledDoesNotReadNightscout() {
        properties.setEnabled(false);
        treatments.add(quickWizardCarbs(NOW.minusSeconds(40)));

        scheduler.check();

        verifyNoInteractions(readClient, writeClient);
    }

    @Test
    void failedWriteNotifiesOnceAndRetries() {
        treatments.add(quickWizardCarbs(NOW.minusSeconds(40)));
        doThrow(new IllegalStateException("HTTP 500")).when(writeClient)
                                                      .addTemporaryTarget(anyString(), anyInt(), anyInt());

        scheduler.check();
        scheduler.check();

        verify(writeClient, times(2)).addTemporaryTarget("Hypo", 160, 120);
        verify(homeAssistant, times(1)).sendNotification(contains("Hipo"));
    }

    @Test
    void failedReadNotifiesOnlyOnce() {
        when(readClient.getTreatments(any(), any())).thenThrow(new RuntimeException("timeout"));

        scheduler.check();
        scheduler.check();

        verify(homeAssistant, times(1)).sendNotification(anyString());
    }

    private static Treatment quickWizardCarbs(Instant at) {
        Treatment t = new Treatment();
        t.setEventType("Carb Correction");
        t.setApp("AAPS");
        t.setCarbs(3.0);
        t.setNotes("tabletka z glukozą 3 gramy");
        t.setIsValid(true);
        t.setDate(at.toEpochMilli());
        return t;
    }

    private static Treatment temporaryTarget(Instant at) {
        Treatment t = new Treatment();
        t.setEventType("Temporary Target");
        t.setApp("AAPS");
        t.setReason("Hypo");
        t.setTargetBottom(160.0);
        t.setTargetTop(160.0);
        t.setDuration(120.0);
        t.setIsValid(true);
        t.setDate(at.toEpochMilli());
        return t;
    }
}
