package pl.diabetes.calculator.cache;

import lombok.Getter;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

public class MealCache {

    @Getter
    private static final List<SingleFoodQueryResult> mealFoods = new ArrayList<>();

    /**
     * The foods added in the last hours, also after the meal timer has sent the meal's WBT and closed the meal: the
     * informational list "meals since the last bolus" ({@code bolus.MealsSinceBolus}) and the edits use them.
     * Pruned by the reader; undo, delete and edit change it together with the open meal.
     */
    @Getter
    private static final List<SingleFoodQueryResult> recentFoods = new ArrayList<>();

    public static void addFood(SingleFoodQueryResult result) {
        mealFoods.add(result);
        recentFoods.removeIf(food -> food.getAddedAt()
                                         .isBefore(result.getAddedAt()
                                                         .minus(java.time.Duration.ofHours(3))));
        recentFoods.add(result);
    }

    /** After a restart: the foods of the last hours, from the history. Only into an empty list. */
    public static void restoreRecent(List<SingleFoodQueryResult> foods) {
        if (recentFoods.isEmpty()) {
            recentFoods.addAll(foods);
        }
    }

    /** The meal timer sent the WBT: the open meal is empty, the foods stay in {@link #recentFoods}. */
    public static void closeMeal() {
        mealFoods.clear();
    }

    /** Forgets everything (tests). */
    public static void clearMeal() {
        mealFoods.clear();
        recentFoods.clear();
    }

    public static boolean containsFood(UUID id) {
        return mealFoods.stream()
                        .anyMatch(meal -> id.equals(meal.getId()));
    }

    public static void removeFoodById(UUID id) {
        Optional<SingleFoodQueryResult> found = mealFoods.stream()
                                                         .filter(meal -> id.equals(meal.getId()))
                                                         .findFirst();
        found.ifPresent(mealFoods::remove);
        recentFoods.removeIf(food -> id.equals(food.getId()));
    }

    /** Puts the given food in place of the food with the same id, if it is still in the meal. */
    public static void replaceFood(SingleFoodQueryResult food) {
        recentFoods.replaceAll(old -> food.getId()
                                          .equals(old.getId()) ? food : old);
        for (int i = 0; i < mealFoods.size(); i++) {
            if (food.getId()
                    .equals(mealFoods.get(i)
                                     .getId())) {
                mealFoods.set(i, food);
                return;
            }
        }
    }

    /**
     * The food in the open meal or, after the meal timer closed it, in {@link #recentFoods}: the bolus dose and the
     * reminder are calculated from the recent foods, so an edit must reach them too.
     */
    public static Optional<SingleFoodQueryResult> findFood(UUID id) {
        return Stream.concat(mealFoods.stream(), recentFoods.stream())
                     .filter(meal -> id.equals(meal.getId()))
                     .findFirst();
    }
}
