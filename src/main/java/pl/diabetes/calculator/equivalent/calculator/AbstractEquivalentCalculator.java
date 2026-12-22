package pl.diabetes.calculator.equivalent.calculator;

import pl.diabetes.calculator.equivalent.calculator.model.Equivalent;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;

public abstract class AbstractEquivalentCalculator {

    abstract Equivalent calculateEquivalent(FoodItem item, double queryCount);

    final double getMultiplier(FoodItem item, double queryCount) {
        return queryCount / item.getPortion();
    }
}
