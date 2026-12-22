package pl.diabetes.calculator.service;

import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;

import java.util.List;

/** Published by {@link MealService#submitMeals} after the foods were added to the meal. */
public record MealsSubmittedEvent(List<SingleFoodQueryResult> foods) {
}
