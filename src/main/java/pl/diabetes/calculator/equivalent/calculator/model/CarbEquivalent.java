package pl.diabetes.calculator.equivalent.calculator.model;

import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;

import java.util.List;
import java.util.stream.Collectors;

public class CarbEquivalent extends Equivalent {
    public CarbEquivalent(double equivalent) {
        super(equivalent);
    }

    public static CarbEquivalent combine(List<SingleFoodQueryResult> results) {
        return new CarbEquivalent(Equivalent.combine(results.stream()
                                                            .map(SingleFoodQueryResult::getCarbEquivalent)
                                                            .collect(Collectors.toSet())));
    }
}
