package pl.diabetes.calculator.model.food.query.result;

import lombok.Getter;
import lombok.Setter;
import pl.diabetes.calculator.cache.ProfileCache;
import pl.diabetes.calculator.equivalent.calculator.CarbCalculator;
import pl.diabetes.calculator.equivalent.calculator.ProteinFatEquivalentCalculator;
import pl.diabetes.calculator.equivalent.calculator.model.CarbEquivalent;
import pl.diabetes.calculator.equivalent.calculator.model.ProteinFatEquivalent;
import pl.diabetes.calculator.helpers.Emoji;
import pl.diabetes.calculator.helpers.FoodNameInflection;
import pl.diabetes.calculator.helpers.MessageResponseUtil;
import pl.diabetes.calculator.helpers.NumberUtil;
import pl.diabetes.calculator.helpers.UnitParser;
import pl.diabetes.calculator.model.CountModifier;
import pl.diabetes.calculator.model.FoodQueryResult;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;
import java.util.UUID;

@Getter
public class SingleFoodQueryResult {

    public static final String NO_UNIT = "brak jednostki";

    private final UUID id;
    /** When the meal was added to the meal (set again on submit); used by the missing-bolus reminder. */
    @Setter
    private Instant addedAt = Instant.now();
    /** Identifier of this food's WW treatment in Nightscout, for undo; null until sent or when Nightscout failed. */
    @Setter
    private String nightscoutCarbId;
    /** Date of that treatment (millisecond precision, as Nightscout keeps it). */
    @Setter
    private Instant nightscoutCarbAt;
    private final CountModifier countModifier;
    private final Double count;
    private final FoodItem item;
    private final CarbEquivalent carbEquivalent;
    private final ProteinFatEquivalent proteinFatEquivalent;

    public SingleFoodQueryResult(FoodQueryResult foodQueryResult) {
        this(UUID.randomUUID(), foodQueryResult.getItems()
                                               .get(0), foodQueryResult.getCountModifier(),
             foodQueryResult.getCount());
    }

    private SingleFoodQueryResult(UUID id, FoodItem item, CountModifier countModifier, Double count) {
        this.id = id;
        this.item = item;
        this.countModifier = countModifier;
        this.count = count;
        double multipliedCount = count * getCountMultiplier(countModifier);
        this.carbEquivalent = new CarbCalculator().calculateEquivalent(item, multipliedCount);
        this.proteinFatEquivalent = new ProteinFatEquivalentCalculator().calculateEquivalent(item, multipliedCount);
    }

    /**
     * The same food (same id, time and Nightscout entry) with another count, e.g. 30% of the added portion; the
     * equivalents are calculated again for the new count.
     */
    public SingleFoodQueryResult withCount(double newCount) {
        SingleFoodQueryResult copy = new SingleFoodQueryResult(id, item, countModifier, newCount);
        copy.setAddedAt(addedAt);
        copy.setNightscoutCarbId(nightscoutCarbId);
        copy.setNightscoutCarbAt(nightscoutCarbAt);
        return copy;
    }

    /** A food added before a restart, built again from its history row. */
    public static SingleFoodQueryResult restore(UUID id, FoodItem item, CountModifier modifier, Double count,
                                                Instant addedAt, String nightscoutCarbId, Instant nightscoutCarbAt) {
        SingleFoodQueryResult food = new SingleFoodQueryResult(id, item, modifier, count);
        food.setAddedAt(addedAt);
        food.setNightscoutCarbId(nightscoutCarbId);
        food.setNightscoutCarbAt(nightscoutCarbAt);
        return food;
    }

    public static Double getCountMultiplier(CountModifier modifier) {
        return switch (modifier) {
            case SMALL -> 0.8;
            case NORMAL -> 1.0;
            case BIG -> 1.2;
        };
    }

    /** E.g. {@code 2 kromki chleba}: the food's name in the genitive after its count and unit (docs §8.4). */
    public static void addFoodItemRow(List<String> response, Double count, CountModifier countModifier, FoodItem item) {
        addFoodItemRow(response, count, countModifier, item, null);
    }

    /**
     * @param plural the unit's plural when it is not in the food DB yet (a unit the AI proposes); null to read it
     *               from the units
     */
    public static void addFoodItemRow(List<String> response, Double count, CountModifier countModifier, FoodItem item,
                                      String plural) {
        if (NO_UNIT.equals(item.getUnit())) {
            response.add(item.getName());
            return;
        }
        String unit = plural != null && count != 1 ? plural
                : UnitParser.getUnitVersionDependingOnCount(count, item.getUnit());
        // "2 kubki kompotu owocowego"; only for display, the Nightscout note keeps the name as it is
        response.add(quantity(count, countModifier, unit) + " " + FoodNameInflection.genitive(item.getName()));
    }

    /** {@code 1 mała kromka}: the count, the size agreeing with the unit (when not normal) and the unit. */
    private static String quantity(Double count, CountModifier countModifier, String unit) {
        StringJoiner text = new StringJoiner(" ");
        text.add(MessageResponseUtil.parseCount(count));
        if (countModifier != null && countModifier != CountModifier.NORMAL) {
            text.add(countModifier.labelFor(unit));
        }
        text.add(unit);
        return text.toString();
    }

    public static void addInsulinCarbProteinFat(List<String> response, ProfileCache profileCache, CarbEquivalent carbEquivalent, ProteinFatEquivalent proteinFatEquivalent) {
        response.add(String.format(Emoji.SYRINGE.getUnicode() + " Dawka %s IU",
                                   carbEquivalent.calculateInsulinDose(profileCache)));
        addCarbProteinFat(response, carbEquivalent, proteinFatEquivalent);
    }

    public static void addCarbProteinFat(List<String> response, CarbEquivalent carbEquivalent, ProteinFatEquivalent proteinFatEquivalent) {
        if (!carbEquivalent.isNegligible()) {
            response.add(String.format(Emoji.WHEAT.getUnicode() + " WW: %s", carbEquivalent));
        }
        if (!proteinFatEquivalent.isNegligible()) {
            response.add(String.format(Emoji.MEAT.getUnicode() + " WBT: %s", proteinFatEquivalent));
        }

    }

    public String getNightscoutFoodCompositionNote(boolean withDot) {
        return getNightscoutFoodCompositionNote(count, countModifier, item, withDot);
    }

    /**
     * E.g. {@code 2 kromki chleb}, {@code 1 mała kromka chleb} (the size since 21.12.2026, so the notes say what the
     * values are); a custom meal (photo, manual) has no real unit, so only its name.
     */
    public static String getNightscoutFoodCompositionNote(Double count, CountModifier countModifier, FoodItem item,
                                                          boolean withDot) {
        String prefix = withDot ? MessageResponseUtil.DOT : "";
        if (NO_UNIT.equals(item.getUnit()) || count == null) {
            return prefix + item.getName();
        }
        String unit = UnitParser.getUnitVersionDependingOnCount(count, item.getUnit());
        return prefix + quantity(count, countModifier, unit) + " " + item.getName();
    }
}
