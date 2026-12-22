package pl.diabetes.calculator.foodlookup;

import java.util.List;

/**
 * What the AI food lookup asks the models (docs §8.16).
 *
 * @param query      the whole query as said ("dwa kubki kakao"), for the unit; null when there is none
 * @param name       the food name from the query
 * @param unit       the unit the user gave, which the models keep; null when they choose it from {@code units} or
 *                   propose a new one
 * @param countGiven whether the query gives a count ("dwa kubki"): then the models do not choose grams
 * @param units      the units of the food DB
 */
public record FoodLookupRequest(String query, String name, String unit, boolean countGiven, List<String> units) {

    public static final int GRAM_PORTION = 100;

    /** A lookup for this unit, without a list of units (the models keep the unit). */
    public static FoodLookupRequest fixed(String name, String unit) {
        return new FoodLookupRequest(null, name, unit, true, List.of());
    }

    public boolean unitGiven() {
        return unit != null;
    }

    /** The same request with the unit fixed (stage 2 keeps the unit stage 1 chose). */
    public FoodLookupRequest withUnit(String fixedUnit) {
        return new FoodLookupRequest(query, name, fixedUnit, countGiven, units);
    }

    /** The portion the values are for: 100 g, or 1 of any other unit. */
    public static int portion(String unit) {
        return "g".equals(unit) ? GRAM_PORTION : 1;
    }
}
