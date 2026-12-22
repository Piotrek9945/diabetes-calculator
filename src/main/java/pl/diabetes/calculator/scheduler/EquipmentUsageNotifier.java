package pl.diabetes.calculator.scheduler;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.client.HomeAssistantClient;
import pl.diabetes.calculator.model.response.EquipmentUsageTime;
import pl.diabetes.calculator.service.MainService;

@Component
@RequiredArgsConstructor
public class EquipmentUsageNotifier {

    private static final long DAY = 1000 * 60 * 60 * 24;

    private final MainService mainService;
    private final HomeAssistantClient homeAssistantClient;

    //    @Scheduled(cron = "0 0 9 * * *")
//    @Scheduled(cron = "0 0 15 * * *")
//    @Scheduled(cron = "0 0 21 * * *")
    public void checkEquipmentUsage() {
        EquipmentUsageTime equipmentUsageTime = mainService.getEquipmentUsageTime();
        long cannulaUsage = equipmentUsageTime.getCannulaUsageTimeInMillis();
        long reservoirUsage = equipmentUsageTime.getReservoirUsageTimeInMillis();
        if (isCannulaChange(cannulaUsage) && isReservoirChange(reservoirUsage)) {
            homeAssistantClient.sendNotification("Czas na wymianę wkłucia oraz zbiornika");
        } else if (isReservoirChange(reservoirUsage)) {
            homeAssistantClient.sendNotification("Czas na wymianę zbiornika");
        } else if (isCannulaChange(cannulaUsage)) {
            homeAssistantClient.sendNotification("Czas na wymianę wkłucia");
        }
    }

    private boolean isCannulaChange(long cannulaUsage) {
        return cannulaUsage > DAY * 1;
    }

    private boolean isReservoirChange(long reservoirUsage) {
        return reservoirUsage > DAY * 6;
    }
}
