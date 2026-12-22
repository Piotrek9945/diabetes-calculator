package pl.diabetes.calculator.equivalent.calculator.model;

import java.time.Duration;
import java.util.Locale;
import java.util.OptionalDouble;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extended carbs AndroidAPS gets for a meal's WBT.
 *
 * @param grams           carbs of the entry
 * @param startDelay      start, counted from the first food of the meal
 * @param durationMinutes how long AAPS spreads the carbs (it splits them into 15-minute portions)
 * @param percent         part of the WBT sent, in % (depends on the meal, {@code WbtEcarbsProperties#factorFor})
 * @param wbt             the meal's full WBT
 */
public record ExtendedCarbsPlan(int grams, Duration startDelay, int durationMinutes, int percent, double wbt) {

    /** Last line of the WBT entry's note, e.g. {@code 〰 eCarbs 63% z 4,1 WBT}. */
    private static final Pattern NOTE_LINE = Pattern.compile("〰 eCarbs (\\d+)% z (\\d+(?:[.,]\\d+)?) WBT");

    /** The line appended to the WBT entry's note, so reports know the full WBT without meal history. */
    public String noteLine() {
        return "〰 eCarbs %d%% z %s WBT".formatted(percent, String.format(Locale.forLanguageTag("pl"), "%.1f", wbt));
    }

    /** The full WBT from a note with {@link #noteLine()}, empty without it. */
    public static OptionalDouble wbtFromNote(String note) {
        if (note == null) {
            return OptionalDouble.empty();
        }
        Matcher m = NOTE_LINE.matcher(note);
        return m.find() ? OptionalDouble.of(Double.parseDouble(m.group(2)
                                                                .replace(',', '.'))) : OptionalDouble.empty();
    }

    /** True for the {@link #noteLine()} line, which is not a food. */
    public static boolean isNoteLine(String line) {
        return line != null && NOTE_LINE.matcher(line)
                                        .find();
    }
}
