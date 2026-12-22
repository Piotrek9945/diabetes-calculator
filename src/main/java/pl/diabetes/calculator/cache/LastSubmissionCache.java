package pl.diabetes.calculator.cache;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.client.NightscoutWriteClient;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Sends a food's WW to Nightscout at once and remembers the foods of the last submission (one query, e.g. "2 kromki
 * chleba i jogurt", or one custom meal), so {@code MealService.undoLastMeal} can undo all of them.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LastSubmissionCache {

    private final NightscoutWriteClient nightscoutWriteClient;
    private final List<SingleFoodQueryResult> lastSubmission = new ArrayList<>();

    /**
     * Posts the food's carbs (rounded WW grams, duration 0) and stores the treatment identifier in the food. A
     * Nightscout failure is only logged: the meal is already saved and the user would not know what to do with it.
     */
    public void addCarb(SingleFoodQueryResult food) {
        try {
            Instant at = Instant.now()
                                .truncatedTo(ChronoUnit.MILLIS);
            food.setNightscoutCarbId(nightscoutWriteClient.addCarb(food.getCarbEquivalent()
                                                                       .getRoundedToIntGrams(), 0,
                                                                   food.getNightscoutFoodCompositionNote(false), at));
            food.setNightscoutCarbAt(at);
        } catch (RuntimeException e) {
            log.error("Nie udało się zapisać węglowodanów w Nightscout", e);
        }
    }

    public synchronized void remember(List<SingleFoodQueryResult> submission) {
        lastSubmission.clear();
        lastSubmission.addAll(submission);
    }

    public synchronized List<SingleFoodQueryResult> getLast() {
        return List.copyOf(lastSubmission);
    }

    /** Forgets an undone food, so a partly failed undo can be repeated for the rest. */
    public synchronized void forget(UUID foodId) {
        lastSubmission.removeIf(food -> foodId.equals(food.getId()));
    }

    /** Puts the given food (e.g. with a changed portion) in place of the food with the same id. */
    public synchronized void replace(SingleFoodQueryResult food) {
        lastSubmission.replaceAll(old -> food.getId()
                                             .equals(old.getId()) ? food : old);
    }
}
