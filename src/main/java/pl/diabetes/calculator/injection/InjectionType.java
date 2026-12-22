package pl.diabetes.calculator.injection;

public enum InjectionType {
    INFUSION_SET, SENSOR;

    public static InjectionType getEnum(String value) {
        return InjectionType.valueOf(value.toUpperCase());
    }
}
