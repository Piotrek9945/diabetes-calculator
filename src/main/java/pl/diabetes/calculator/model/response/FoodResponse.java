package pl.diabetes.calculator.model.response;

import com.fasterxml.jackson.annotation.JsonProperty;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;

import java.util.List;

/**
 * A food of the food DB as served by {@code GET /food}, {@code /food/{id}}, {@code /food/recent} and returned by
 * {@code POST}/{@code PUT /food}: the former Nightscout document with {@code names} (equal names in order, the first is
 * the main name) instead of one {@code name}.
 */
public record FoodResponse(@JsonProperty("_id") String id, String type, String category, String subcategory,
                           List<String> names, Integer portion,
                           @com.fasterxml.jackson.databind.annotation.JsonSerialize(using = pl.diabetes.calculator.helpers.CarbsJsonSerializer.class)
                           Double carbs, Integer fat, Integer protein,
                           Integer energy, Integer gi, String unit, @JsonProperty("created_at") String createdAt) {

    public static FoodResponse of(FoodItem item) {
        return new FoodResponse(item.get_id(), item.getType(), item.getCategory(), item.getSubcategory(),
                                item.nameList(), item.getPortion(), item.getCarbs(), item.getFat(), item.getProtein(),
                                item.getEnergy(), item.getGi(), item.getUnit(), item.getCreated_at());
    }

    public static List<FoodResponse> of(List<FoodItem> items) {
        return items.stream()
                    .map(FoodResponse::of)
                    .toList();
    }
}
