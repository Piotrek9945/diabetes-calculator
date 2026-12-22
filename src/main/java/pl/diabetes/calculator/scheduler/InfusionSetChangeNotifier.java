package pl.diabetes.calculator.scheduler;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.client.HomeAssistantClient;
import pl.diabetes.calculator.service.MainService;

import java.time.Duration;

/**
 * Sends one "time to change the infusion set" notification (tag {@link HomeAssistantClient#INFUSION_SET_TAG}) when the
 * infusion set has been used for more than 3 days. Resetting the timer ("Resetuj" in the app) withdraws it
 * ({@link MainService#resetCannulaUsageTime()}). It is sent again only after the next reset and another 3 days (or after
 * the application restarts while the set is still overdue).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class InfusionSetChangeNotifier {

    static final long LIFE_MILLIS = Duration.ofDays(3).toMillis();
    static final String MESSAGE = "Czas na zmianę zestawu infuzyjnego";

    private final MainService mainService;
    private final HomeAssistantClient homeAssistantClient;
    private boolean notified;

    @Scheduled(fixedDelay = 10 * 60 * 1000, initialDelay = 60 * 1000)
    public void check() {
        try {
            long usage = mainService.getEquipmentUsageTime().getCannulaUsageTimeInMillis();
            if (usage <= LIFE_MILLIS) {
                notified = false;
            } else if (!notified) {
                homeAssistantClient.sendNotification(MESSAGE, HomeAssistantClient.INFUSION_SET_TAG, 0);
                notified = true;
                log.info("Powiadomienie o wymianie zestawu infuzyjnego wysłane");
            }
        } catch (RuntimeException e) {
            log.warn("Sprawdzenie czasu zestawu infuzyjnego nie powiodło się: {}", e.getMessage());
        }
    }
}
