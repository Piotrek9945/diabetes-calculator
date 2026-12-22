package pl.diabetes.calculator.model;

import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.exception.FoodQueryException;
import pl.diabetes.calculator.exception.NoFoodNameInQueryException;
import pl.diabetes.calculator.helpers.CountParser;
import pl.diabetes.calculator.helpers.StuckNameAndUnitFixer;
import pl.diabetes.calculator.helpers.UnitParser;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Splits one food of a query ("3 duże łyżki śmietany") into count, size, unit and food name (docs §8.4). The name is
 * left inflected: the food search compares base forms.
 */
@Component
public class FoodQueryBuilder {

    /** How many leading words may hold the count and the size. */
    private static final int LEADING_WORDS = 4;

    public FoodQuery build(String query) throws FoodQueryException {
        PreparedText preparedQuery = StuckNameAndUnitFixer.applyIfNeeded(new PreparedText(query));
        List<String> all = Arrays.stream(preparedQuery.get()
                                                      .split(" "))
                                 .filter(word -> !word.isEmpty())
                                 .toList();
        if (all.isEmpty()) {
            throw new NoFoodNameInQueryException();
        }
        List<String> leading = all.subList(0, Math.min(LEADING_WORDS, all.size()));

        int nameStart = nameStart(all);
        // only units: the last unit word is the name ("5 paluszków"), a food counted in pieces
        boolean unitWordIsName = false;
        if (nameStart < 0) {
            nameStart = lastUnitWord(all);
            if (nameStart < 0) {
                throw new NoFoodNameInQueryException();
            }
            unitWordIsName = true;
        }

        // the unit: the first unit word before the name, else one after it ("pizza 280 g")
        String unitWord = null;
        Optional<String> unit = Optional.empty();
        for (int i = 0; i < all.size() && unit.isEmpty(); i++) {
            if (i == nameStart) {
                if (unitWordIsName) {
                    break;
                }
                continue;
            }
            unit = UnitParser.parseUnit(all.get(i));
            if (unit.isPresent()) {
                unitWord = all.get(i);
            }
        }

        Optional<CountModifier> multiplier = leading.stream()
                                                    .map(CountParser::parseMultiplier)
                                                    .flatMap(Optional::stream)
                                                    .findFirst();
        if (unit.isPresent()) {
            String unitName = unit.get();
            if (unitName.equals("łyżka") && multiplier.isPresent() && multiplier.get()
                                                                                .equals(CountModifier.BIG)) {
                multiplier = Optional.empty();
            } else if (unitName.equals("łyżeczka") && multiplier.isPresent() && multiplier.get()
                                                                                          .equals(CountModifier.SMALL)) {
                multiplier = Optional.empty();
            }
        }

        String name = name(all, nameStart);
        if (StringUtils.isBlank(name)) {
            throw new NoFoodNameInQueryException();
        }

        String firstWord = all.get(0);
        Double count = null;
        if (CountParser.isIntegerPercentage(firstWord)) {
            count = Double.parseDouble(firstWord.replace("%", "")) / 100;
        } else {
            try {
                count = CountParser.parseCount(leading);
            } catch (NumberFormatException e) {
                // no count
            }
        }
        if (count != null && !(count > 0)) {
            count = null;
        }

        FoodQuery foodQuery;
        if (count == null && unit.isEmpty()) {
            foodQuery = new FoodQuery(name);
        } else {
            foodQuery = new FoodQuery(name, count == null ? 1.0 : count, unit.orElse("sztuka"), unitWord);
        }
        multiplier.ifPresent(foodQuery::setCountModifier);
        return foodQuery;
    }

    /** The first word that is not a percent, unit, count, size or "i"; -1 when there is none. */
    private static int nameStart(List<String> words) {
        for (int i = 0; i < words.size(); i++) {
            String word = words.get(i);
            if (!CountParser.isIntegerPercentage(word) && !UnitParser.isUnit(word) && !CountParser.isCount(word)
                    && !CountParser.isMultiplier(word) && !"i".equals(word)) {
                return i;
            }
        }
        return -1;
    }

    private static int lastUnitWord(List<String> words) {
        for (int i = words.size() - 1; i >= 0; i--) {
            if (UnitParser.isUnit(words.get(i)) && !CountParser.isCount(words.get(i))) {
                return i;
            }
        }
        return -1;
    }

    /**
     * The words from {@code start}, without a trailing size word ("jabłko duże"), a trailing count with unit ("pizza
     * 280 g") and the linking "oraz".
     */
    private static String name(List<String> words, int start) {
        List<String> name = new ArrayList<>(words.subList(start, words.size()));
        while (name.size() > 1) {
            String last = name.get(name.size() - 1);
            if (CountParser.isMultiplier(last) || CountParser.isCount(last) || UnitParser.isUnit(last)) {
                name.remove(name.size() - 1);
            } else {
                break;
            }
        }
        name.removeIf("oraz"::equals);
        return String.join(" ", name);
    }
}
