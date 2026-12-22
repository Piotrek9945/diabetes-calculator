package pl.diabetes.calculator.helpers;

public class NumberUtil {

    public static int roundToInt(double value) {
        return (int) Math.round(value);
    }

    public static String roundDoubleToOneDecimalPlace(double value) {
        return String.format("%.1f", value);
    }

    public static double roundToTwoDecimalPlaces(double value) {
        return java.math.BigDecimal.valueOf(value)
                                   .setScale(2, java.math.RoundingMode.HALF_UP)
                                   .doubleValue();
    }
}
