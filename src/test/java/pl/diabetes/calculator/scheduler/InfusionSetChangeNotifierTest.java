package pl.diabetes.calculator.scheduler;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.client.HomeAssistantClient;
import pl.diabetes.calculator.model.entity.Equipment;
import pl.diabetes.calculator.model.response.EquipmentUsageTime;
import pl.diabetes.calculator.service.MainService;

import java.time.Duration;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InfusionSetChangeNotifierTest {

    private final MainService mainService = mock(MainService.class);
    private final HomeAssistantClient homeAssistant = mock(HomeAssistantClient.class);
    private final InfusionSetChangeNotifier notifier = new InfusionSetChangeNotifier(mainService, homeAssistant);

    private void cannulaUsedFor(Duration usage) {
        Equipment equipment = new Equipment();
        equipment.setCannulaLastChangeTimestamp(System.currentTimeMillis() - usage.toMillis());
        equipment.setReservoirLastChangeTimestamp(System.currentTimeMillis());
        when(mainService.getEquipmentUsageTime()).thenReturn(new EquipmentUsageTime(equipment, "Dexcom G6"));
    }

    @Test
    void nothingWithinThreeDays() {
        cannulaUsedFor(Duration.ofHours(71));

        notifier.check();

        verify(homeAssistant, never()).sendNotification(anyString(), anyString(), anyInt());
    }

    @Test
    void sendsOnceAfterThreeDaysWithTheInfusionSetTag() {
        cannulaUsedFor(Duration.ofHours(73));

        notifier.check();
        notifier.check();

        verify(homeAssistant, times(1)).sendNotification("Czas na zmianę zestawu infuzyjnego", "infusion_set", 0);
    }

    @Test
    void sendsAgainForTheNextSetAfterAReset() {
        cannulaUsedFor(Duration.ofHours(73));
        notifier.check();
        cannulaUsedFor(Duration.ofHours(1));
        notifier.check();
        cannulaUsedFor(Duration.ofHours(75));
        notifier.check();

        verify(homeAssistant, times(2)).sendNotification(anyString(), anyString(), anyInt());
    }

    @Test
    void retriesWhenHomeAssistantFails() {
        cannulaUsedFor(Duration.ofHours(80));
        doThrow(new RuntimeException("HA down")).when(homeAssistant).sendNotification(anyString(), anyString(), anyInt());

        notifier.check();
        notifier.check();

        verify(homeAssistant, times(2)).sendNotification(anyString(), anyString(), anyInt());
    }
}
