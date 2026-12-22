package pl.diabetes.calculator.equivalent.calculator.model;

import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;

import java.util.List;
import java.util.stream.Collectors;

public class ProteinFatEquivalent extends Equivalent {

    public ProteinFatEquivalent(double equivalent) {
        super(equivalent);
    }

    public static ProteinFatEquivalent combine(List<SingleFoodQueryResult> results) {
        return new ProteinFatEquivalent(Equivalent.combine(results.stream()
                                                                  .map(SingleFoodQueryResult::getProteinFatEquivalent)
                                                                  .collect(Collectors.toSet())));
    }
}