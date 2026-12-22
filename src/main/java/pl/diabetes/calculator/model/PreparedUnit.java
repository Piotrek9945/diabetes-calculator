package pl.diabetes.calculator.model;

import lombok.EqualsAndHashCode;

@EqualsAndHashCode
public class PreparedUnit {
    private final String unit;

    public PreparedUnit(String unit) {
        this.unit = unit;
    }

    public String get() {
        return this.unit;
    }
}
