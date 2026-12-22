package pl.diabetes.calculator.model.request;

import java.util.List;

/**
 * Body of {@code POST /food} and {@code PUT /food/{id}}: the values the web UI form edits. {@code names} are the
 * food's equal names in their order.
 */
public record FoodRequest(List<String> names, String unit, Integer portion, Double carbs, Integer energy) {
}
