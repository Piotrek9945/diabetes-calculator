package pl.diabetes.calculator.scheduler;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.bolus.BolusProposal;
import pl.diabetes.calculator.bolus.MealBolusService;
import pl.diabetes.calculator.bolus.MealsSinceBolus;
import pl.diabetes.calculator.client.HomeAssistantClient;
import pl.diabetes.calculator.config.MealBolusReminderProperties;
import pl.diabetes.calculator.helpers.MealMessage;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;
import pl.diabetes.calculator.service.MealService;
import pl.diabetes.calculator.service.SnackSignalService;
import pl.diabetes.calculator.service.MealsSubmittedEvent;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Notifies through Home Assistant (watch and phone) when insulin is missing after a meal (AD-20, rule chosen
 * 15.12.2026). One check {@code delay} (5 min) after the newest meal: when the dose now (the balance) is at least
 * {@code min-dose}, the reminder is sent. At 5 min the post-meal rise has hardly started, so after a proper bolus the
 * balance is ~0 and nothing is sent. Only when that check is blocked by a glucose rule (or Nightscout could not be
 * read) it is repeated every {@code due-check-interval} until {@code due-until} after the newest meal. A new meal
 * restarts the checks; foods in {@code ignored-food-names} (glucose tablets) start none.
 */
@Component
@Slf4j
public class MealBolusReminder {

    private final MealsSinceBolus mealsSinceBolus;
    private final HomeAssistantClient homeAssistant;
    private final MealService mealService;
    private final MealBolusService mealBolusService;
    private final MealBolusReminderProperties properties;
    private final ScheduledExecutorService executor;
    private final Clock clock;

    private ScheduledFuture<?> pending;
    private Instant newestMeal;

    @Autowired
    public MealBolusReminder(MealsSinceBolus mealsSinceBolus, HomeAssistantClient homeAssistant,
                             MealService mealService, MealBolusService mealBolusService,
                             MealBolusReminderProperties properties) {
        this(mealsSinceBolus, homeAssistant, mealService, mealBolusService, properties,
             Executors.newSingleThreadScheduledExecutor(r -> {
                 Thread thread = new Thread(r, "meal-bolus-reminder");
                 thread.setDaemon(true);
                 return thread;
             }), Clock.systemUTC());
    }

    MealBolusReminder(MealsSinceBolus mealsSinceBolus, HomeAssistantClient homeAssistant, MealService mealService,
                      MealBolusService mealBolusService, MealBolusReminderProperties properties,
                      ScheduledExecutorService executor, Clock clock) {
        this.mealsSinceBolus = mealsSinceBolus;
        this.homeAssistant = homeAssistant;
        this.mealService = mealService;
        this.mealBolusService = mealBolusService;
        this.properties = properties;
        this.executor = executor;
        this.clock = clock;
    }

    @EventListener
    public void onMealsSubmitted(MealsSubmittedEvent event) {
        onMealAdded(event.foods());
    }

    synchronized void onMealAdded(List<SingleFoodQueryResult> added) {
        // a snack signal from the watch alone gets no reminder: no time for a bolus then, the loop covers it (§8.5)
        if (!properties.isEnabled() || added.stream()
                                             .allMatch(food -> mealsSinceBolus.isIgnored(food)
                                                               || SnackSignalService.isSignal(food.getItem() == null ? null
                                                                                                  : food.getItem()
                                                                                                        .getName()))) {
            return;
        }
        newestMeal = clock.instant();
        schedule(properties.getDelay()
                           .toMillis());
    }

    private void schedule(long delayMillis) {
        if (pending != null) {
            pending.cancel(false);
        }
        pending = executor.schedule(this::check, delayMillis, TimeUnit.MILLISECONDS);
    }

    synchronized void check() {
        try {
            BolusProposal now = mealBolusService.propose();
            if (now == null || now.context()
                                  .balance() == null) {
                // without the treatments the dose is a fallback from the request's carbs only (0 here): check again
                log.info("Przypomnienie o bolusie: brak dawki teraz (brak danych), sprawdzę ponownie");
                repeatIfInTime();
                return;
            }
            if (now.noBolusNow()) {
                log.info("Przypomnienie o bolusie wstrzymane: teraz bez bolusa ({})", now.safetyNote());
                repeatIfInTime();
                return;
            }
            // the correction and the trend move between the reply and this check and are the loop's job: only the
            // meal's carbs not covered by insulin on board count (the dose shown must also reach the minimum)
            if (now.mealDoseNotCovered() < properties.getMinDose() || now.proposedDose() < properties.getMinDose()) {
                log.info("Przypomnienie o bolusie pominięte: węglowodany bez pokrycia {} IU, dawka teraz {} IU, próg {} IU",
                         now.mealDoseNotCovered(), now.proposedDose(), properties.getMinDose());
                return;
            }
            List<SingleFoodQueryResult> foods = mealsSinceBolus.list(now.context()
                                                                        .lastManualBolus(), List.of());
            homeAssistant.sendNotification(mealService.renderMeals(MealMessage.REMINDER_HEADER, foods, now, now),
                                           HomeAssistantClient.MEAL_TAG, HomeAssistantClient.MEAL_TIMEOUT_SECONDS);
        } catch (RuntimeException e) {
            log.error("Przypomnienie o bolusie nie powiodło się", e);
        }
    }

    /** The next check one interval later, while it is still within {@code due-until} of the newest meal. */
    private void repeatIfInTime() {
        long interval = properties.getDueCheckInterval()
                                  .toMillis();
        if (newestMeal != null && clock.instant()
                                       .plusMillis(interval)
                                       .isBefore(newestMeal.plus(properties.getDueUntil()).plusMillis(1))) {
            schedule(interval);
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
