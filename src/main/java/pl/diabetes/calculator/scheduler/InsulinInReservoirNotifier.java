package pl.diabetes.calculator.scheduler;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.client.HomeAssistantClient;
import pl.diabetes.calculator.service.MainService;

@Component
@RequiredArgsConstructor
@Slf4j
public class InsulinInReservoirNotifier {

    private static final int INSULIN_THRESHOLD = 50;
    private static final int RESERVOIR_CHANGE_THRESHOLD = 5;
    private static final long DAY = 1000 * 60 * 60 * 24;

    private final MainService mainService;
    private final HomeAssistantClient homeAssistantClient;

    @Scheduled(cron = "0 0 9 * * *")
    @Scheduled(cron = "0 0 15 * * *")
    @Scheduled(cron = "0 0 21 * * *")
    public void checkEquipmentUsage() {
        Integer remainingInsulin;
        try {
            remainingInsulin = mainService.getInsulinInReservoir();
        } catch (RuntimeException e) {
            notifyError();
            throw new RuntimeException(e);
        }
        if (remainingInsulin == null) {
            log.error("Zwrócono z nightscouta pozostałą ilość insuliny w zbiorniku równą NULL");
            notifyError();
            return;
        }
        if (remainingInsulin < INSULIN_THRESHOLD) {
            if (isReservoirChange(mainService.getEquipmentUsageTime()
                                             .getReservoirUsageTimeInMillis())) {
                log.info(
                        "Mała ilość pozostałej insuliny w zbiorniku: {} i zostanie wysłane powiadomienie, czas na wymianę zbiornika",
                        remainingInsulin);
                homeAssistantClient.sendNotification("Pozostała insulina w zbiorniku: %s, wymienić zbiornik".formatted(
                        remainingInsulin));
            } else {
                log.info("Mała ilość pozostałej insuliny w zbiorniku: {} i zostanie wysłane powiadomienie",
                         remainingInsulin);
                homeAssistantClient.sendNotification("Pozostała insulina w zbiorniku: %s".formatted(remainingInsulin));
            }
        }
    }

    private void notifyError() {
        homeAssistantClient.sendNotification("Błąd podczas sprawdzania pozostałej ilości insuliny w zbiorniku");
    }

    private boolean isReservoirChange(long reservoirUsage) {
        return reservoirUsage > DAY * RESERVOIR_CHANGE_THRESHOLD;
    }
}
