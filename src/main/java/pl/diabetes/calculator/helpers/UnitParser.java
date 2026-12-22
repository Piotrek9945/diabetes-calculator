package pl.diabetes.calculator.helpers;

import pl.diabetes.calculator.model.PreparedText;
import pl.diabetes.calculator.model.entity.FoodUnit;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The units of the food DB in the words of a query (docs §8.4). A word is a unit when, folded (lowercase, no Polish
 * characters), it is the unit's name, plural or one of its spoken forms, or when one of its base forms (Morfologik) is
 * the unit's name ("szklankę" → "szklanka"). The units come from table {@code food_unit} ({@code FoodUnitCache} calls
 * {@link #setUnits}); until then, and in tests without the cache, the {@link DefaultFoodUnits}.
 */
public class UnitParser {

    private static volatile Units units = new Units(DefaultFoodUnits.all());

    public static void setUnits(List<FoodUnit> list) {
        units = new Units(list);
    }

    public static List<FoodUnit> getUnits() {
        return units.list;
    }

    public static Optional<String> parseUnitFromQuery(PreparedText preparedQuery) {
        List<String> words = Arrays.asList(preparedQuery.get()
                                                        .split(" "));
        return words.stream()
                    .map(UnitParser::parseUnit)
                    .flatMap(Optional::stream)
                    .findFirst();
    }

    public static Optional<String> parseUnit(String word) {
        if (word == null || word.isBlank()) {
            return Optional.empty();
        }
        Units current = units;
        String folded = PolishWords.fold(word.trim());
        String unit = current.byForm.get(folded);
        if (unit != null) {
            return Optional.of(unit);
        }
        if (folded.length() < 3) {
            return Optional.empty();
        }
        return PolishWords.lemmas(word.trim())
                          .stream()
                          .map(current.byName::get)
                          .filter(java.util.Objects::nonNull)
                          .findFirst();
    }

    public static boolean isUnit(String word) {
        return parseUnit(word).isPresent();
    }

    public static String getUnitVersionDependingOnCount(double count, String unit) {
        if (count == 1) {
            return unit;
        }
        return getPluralUnit(unit);
    }

    private static String getPluralUnit(String unit) {
        FoodUnit found = units.byExactName.get(unit);
        return found == null || found.getPlural() == null || found.getPlural()
                                                                  .isBlank() ? unit : found.getPlural();
    }

    private static final class Units {
        final List<FoodUnit> list;
        /** Folded name, plural or spoken form → unit name. */
        final Map<String, String> byForm = new HashMap<>();
        /** Folded name → unit name. */
        final Map<String, String> byName = new HashMap<>();
        final Map<String, FoodUnit> byExactName = new HashMap<>();

        Units(List<FoodUnit> list) {
            this.list = List.copyOf(list);
            for (FoodUnit unit : list) {
                byExactName.put(unit.getName(), unit);
                byName.put(PolishWords.fold(unit.getName()), unit.getName());
                byForm.putIfAbsent(PolishWords.fold(unit.getName()), unit.getName());
                if (unit.getPlural() != null && !unit.getPlural()
                                                     .isBlank()) {
                    byForm.putIfAbsent(PolishWords.fold(unit.getPlural()), unit.getName());
                }
                for (String form : unit.getForms()) {
                    byForm.putIfAbsent(PolishWords.fold(form), unit.getName());
                }
            }
        }
    }
}
