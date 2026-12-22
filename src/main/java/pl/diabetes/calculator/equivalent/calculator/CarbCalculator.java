package pl.diabetes.calculator.equivalent.calculator;

import pl.diabetes.calculator.equivalent.calculator.model.CarbEquivalent;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;

public class CarbCalculator extends AbstractEquivalentCalculator {

    @Override
    public CarbEquivalent calculateEquivalent(FoodItem item, double queryCount) {
        double multiplier = getMultiplier(item, queryCount);
        return new CarbEquivalent(multiplier * calculateTheEquivalent(item));
    }

    private double calculateTheEquivalent(FoodItem item) {
        return item.getCarbs() / (double) 10;
    }
}
