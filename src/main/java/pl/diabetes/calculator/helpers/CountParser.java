package pl.diabetes.calculator.helpers;

import pl.diabetes.calculator.model.CountModifier;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

public class CountParser {

    public static boolean isIntegerPercentage(String word) {
        return Pattern.compile("\\d+%")
                      .asPredicate()
                      .test(word);
    }

    public static Double parseCount(List<String> words) {
        Double count = words.stream()
                            .filter(CountParser::isCount)
                            .map(word -> parseCount(word).get())
                            .findFirst()
                            .orElse(null);
        if (count == null) {
            throw new NumberFormatException("Could not parse count from query");
        }
        return count;
    }

    private static Optional<Double> parseCount(String word) {
        if ("połowa".equalsIgnoreCase(word) || "połowy".equalsIgnoreCase(word) || "połówka".equalsIgnoreCase(word) || "połówki".equalsIgnoreCase(
                word) || "pół".equalsIgnoreCase(word)) {
            return Optional.of(0.5);
        }
        if ("jeden".equalsIgnoreCase(word) || "jedna".equalsIgnoreCase(word) || "jedno".equalsIgnoreCase(word)) {
            return Optional.of(1.0);
        }
        if ("półtora".equalsIgnoreCase(word)) {
            return Optional.of(1.5);
        }
        if ("dwa".equalsIgnoreCase(word) || "dwie".equalsIgnoreCase(word)) {
            return Optional.of(2.0);
        }
        if ("trzy".equalsIgnoreCase(word)) {
            return Optional.of(3.0);
        }
        if ("cztery".equalsIgnoreCase(word)) {
            return Optional.of(4.0);
        }
        if ("pięć".equalsIgnoreCase(word)) {
            return Optional.of(5.0);
        }
        if ("sześć".equalsIgnoreCase(word)) {
            return Optional.of(6.0);
        }
        if ("siedem".equalsIgnoreCase(word)) {
            return Optional.of(7.0);
        }
        if ("osiem".equalsIgnoreCase(word)) {
            return Optional.of(8.0);
        }
        if ("dziewięć".equalsIgnoreCase(word)) {
            return Optional.of(9.0);
        }
        return Optional.of(Double.parseDouble(word));
    }

    public static Optional<CountModifier> parseMultiplier(String word) {
        if ("mały".equalsIgnoreCase(word) || "małe".equalsIgnoreCase(word) || "małego".equalsIgnoreCase(word) || "mała".equalsIgnoreCase(
                word)) {
            return Optional.of(CountModifier.SMALL);
        }
        if ("średni".equalsIgnoreCase(word) || "średnie".equalsIgnoreCase(word) || "średniego".equalsIgnoreCase(word) || "średnia".equalsIgnoreCase(
                word)) {
            return Optional.of(CountModifier.NORMAL);
        }
        if ("duży".equalsIgnoreCase(word) || "duże".equalsIgnoreCase(word) || "dużego".equalsIgnoreCase(word) || "duża".equalsIgnoreCase(
                word)) {
            return Optional.of(CountModifier.BIG);
        }
        return Optional.empty();
    }

    public static boolean isCount(String word) {
        try {
            parseCount(word);
        } catch (NumberFormatException | NullPointerException e) {
            return false;
        }
        return true;
    }

    public static boolean isMultiplier(String word) {
        Optional<CountModifier> multiplier;
        try {
            multiplier = parseMultiplier(word);
        } catch (NumberFormatException | NullPointerException e) {
            return false;
        }
        return multiplier.isPresent();
    }
}
