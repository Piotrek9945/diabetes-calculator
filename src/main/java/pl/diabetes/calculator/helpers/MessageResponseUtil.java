package pl.diabetes.calculator.helpers;

import java.text.DecimalFormat;

public class MessageResponseUtil {

    public static final String DOT = "• ";
    public static final String SPACE = " ";
    public static final String ENTER = "\r\n";
    public static final String SEPARATOR = "——————————" + ENTER;

    public static String parseCount(double count) {
        try {
            Integer intVal = Integer.parseInt(String.valueOf(count));
            return String.valueOf(intVal);
        } catch (NumberFormatException e) {
            DecimalFormat df = new DecimalFormat("#.##");
            return df.format(count);
        }
    }
}
