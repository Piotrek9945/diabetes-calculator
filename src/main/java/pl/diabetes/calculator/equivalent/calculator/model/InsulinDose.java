package pl.diabetes.calculator.equivalent.calculator.model;

import lombok.AllArgsConstructor;
import lombok.Getter;
import pl.diabetes.calculator.helpers.NumberUtil;

@Getter
@AllArgsConstructor
public class InsulinDose {
    private final double insulinDose;

    @Override
    public String toString() {
        return NumberUtil.roundDoubleToOneDecimalPlace(insulinDose);
    }
}
