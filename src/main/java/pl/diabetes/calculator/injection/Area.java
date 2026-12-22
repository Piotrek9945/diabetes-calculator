package pl.diabetes.calculator.injection;

public enum Area {
    LEFT_BELLY, RIGHT_BELLY, LEFT_ARM, RIGHT_ARM, LEFT_LEG, RIGHT_LEG, LEFT_BUTT, RIGHT_BUTT;

    public static Area getEnum(String value) {
        return Area.valueOf(value.toUpperCase());
    }
}
