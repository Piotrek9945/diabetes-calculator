package pl.diabetes.calculator.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.cache.MealCache;
import pl.diabetes.calculator.client.NightscoutWriteClient;
import pl.diabetes.calculator.equivalent.calculator.ExtendedCarbsPlanner;
import pl.diabetes.calculator.equivalent.calculator.model.CarbEquivalent;
import pl.diabetes.calculator.equivalent.calculator.model.ExtendedCarbsPlan;
import pl.diabetes.calculator.equivalent.calculator.model.ProteinFatEquivalent;
import pl.diabetes.calculator.helpers.MessageResponseUtil;
import pl.diabetes.calculator.model.entity.MealHistory;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;
import pl.diabetes.calculator.repository.MealHistoryRepository;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Timer;
import java.util.TimerTask;
import java.util.stream.Collectors;

@Slf4j
@Component
@RequiredArgsConstructor
public class MealSubmitScheduler {

    public static final int MEAL_SUBMIT_DELAY_IN_MINUTES = 30;
    private static boolean isScheduled = false;
    private final NightscoutWriteClient client;
    private final MealHistoryRepository mealHistoryRepository;
    private final ExtendedCarbsPlanner planner;
    private final Timer timer = new Timer();
    private TimerTask submitMealTask;

    public void scheduleMeal() {
        if (!isScheduled) {
            scheduleMealSubmitTask();
        }
    }

    public void cancelScheduler() {
        if (submitMealTask != null) {
            submitMealTask.cancel();
        }
        timer.purge();
        isScheduled = false;
    }

    private void scheduleMealSubmitTask() {
        timer.schedule(createSubmitMealTask(),
                       calculateDelay(MEAL_SUBMIT_DELAY_IN_MINUTES));
        isScheduled = true;
    }

    private int calculateDelay(int minutes) {
        return minutes * 60 * 1000;
    }

    private TimerTask createSubmitMealTask() {
        this.submitMealTask = new TimerTask() {
            @Override
            public void run() {
                isScheduled = false;
                submitMeal();
            }
        };
        return this.submitMealTask;
    }

    /**
     * Sends the meal's WBT as one extended carbs entry ({@link ExtendedCarbsPlanner}), starting the plan's delay after
     * the first food. A meal below the WBT threshold gets a note with its foods instead, so the reports still see them.
     * The WBT entry's identifier is kept on the foods' history rows, so a later change of a food can recalculate it.
     */
    void submitMeal() {
        synchronized (MealCache.class) {
            List<SingleFoodQueryResult> foods = List.copyOf(MealCache.getMealFoods());
            if (foods.isEmpty()) {
                return;
            }
            String note = foods.stream()
                               .map(entry -> entry.getNightscoutFoodCompositionNote(true))
                               .collect(Collectors.joining(MessageResponseUtil.ENTER));
            Optional<ExtendedCarbsPlan> plan = planner.plan(ProteinFatEquivalent.combine(foods),
                                                            CarbEquivalent.combine(foods)
                                                                          .getGrams());
            if (plan.isPresent()) {
                note += MessageResponseUtil.ENTER + plan.get()
                                                        .noteLine();
                Instant firstFood = foods.stream()
                                         .map(SingleFoodQueryResult::getAddedAt)
                                         .min(Comparator.naturalOrder())
                                         .orElseGet(Instant::now);
                // Millisecond precision: the time is stored in meal history and used there to find the meal's rows.
                Instant at = firstFood.plus(plan.get()
                                                .startDelay())
                                      .truncatedTo(ChronoUnit.MILLIS);
                String identifier = client.addCarb(plan.get()
                                                       .grams(), plan.get()
                                                                     .durationMinutes(), note, at);
                if (identifier != null) {
                    rememberExtendedCarbs(foods, identifier, at);
                }
            } else {
                try {
                    client.addNote(note);
                } catch (RuntimeException e) {
                    log.error("Meal note for Nightscout failed", e);
                }
            }
            MealCache.closeMeal();
        }
    }

    private void rememberExtendedCarbs(List<SingleFoodQueryResult> foods, String identifier, Instant at) {
        try {
            List<MealHistory> rows = mealHistoryRepository.findAllById(foods.stream()
                                                                            .map(SingleFoodQueryResult::getId)
                                                                            .toList());
            rows.forEach(row -> {
                row.setNightscoutExtendedCarbsId(identifier);
                row.setExtendedCarbsAt(at);
            });
            mealHistoryRepository.saveAll(rows);
        } catch (RuntimeException e) {
            log.error("WBT sent, but its identifier was not saved in meal history", e);
        }
    }
}
