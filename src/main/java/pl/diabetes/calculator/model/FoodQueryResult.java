package pl.diabetes.calculator.model;

import lombok.Getter;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

@Getter
public class FoodQueryResult {

    private final Double count;
    private final List<FoodItem> items;
    private final FoodQueryResultType type;
    private final CountModifier countModifier;

    public FoodQueryResult(CountModifier countModifier, Double count, FoodItem item, boolean isMultiple) {
        validateCount(count);
        Objects.requireNonNull(item);
        this.count = count;
        this.items = Collections.singletonList(item);
        this.type = isMultiple ? FoodQueryResultType.MULTIPLE : FoodQueryResultType.SINGLE;
        this.countModifier = countModifier == null ? CountModifier.NORMAL : countModifier;
    }

    public FoodQueryResult() {
        this.count = null;
        this.items = new ArrayList<>();
        this.type = FoodQueryResultType.NOTHING;
        this.countModifier = CountModifier.NORMAL;
    }

    private void validateCount(Double count) {
        Objects.requireNonNull(count);
        if (count <= 0) {
            throw new IllegalArgumentException("Count must be greater than 0");
        }
    }
}
