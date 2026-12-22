package pl.diabetes.calculator.foodlookup;

import pl.diabetes.calculator.photo.AgreementFlag;

import java.util.List;

/**
 * One model's answer for one portion of a food.
 *
 * @param known     false when the model does not know the text as food; the numbers are then meaningless
 * @param portionGrams weight of the portion in grams (for unit {@code g} the portion itself), for the values per 100 g
 * @param flag         how sure the model is of the values: GREEN well known, YELLOW an estimate, RED a guess; for an
 *                     answer averaged from several models the worst of them
 * @param reason       for a known answer with a flag other than green: why (shown after "Powód: "); for an answer
 *                     that is not known: why the models gave none, when they were silent; otherwise null
 * @param unit         the unit the values are for (100 g, or 1 of another unit); null when not known (old callers)
 * @param newUnit      whether {@code unit} is not in the food DB yet: a unit the model proposes
 * @param unitPlural   of a new unit: the form after 2-4 ("kubki"); else null
 * @param unitForms    of a new unit: other spoken forms ("kubków", "kubka"); else empty
 */
public record FoodLookupAnswer(String modelLabel, boolean known, String name, double carbs, double protein, double fat,
                               double energy, double portionGrams, AgreementFlag flag, String reason, String unit,
                               boolean newUnit, String unitPlural, List<String> unitForms) {

    public FoodLookupAnswer {
        unitForms = unitForms == null ? List.of() : List.copyOf(unitForms);
    }

    public FoodLookupAnswer(String modelLabel, boolean known, String name, double carbs, double protein, double fat,
                            double energy, double portionGrams, AgreementFlag flag, String reason) {
        this(modelLabel, known, name, carbs, protein, fat, energy, portionGrams, flag, reason, null, false, null,
             List.of());
    }

    public FoodLookupAnswer(String modelLabel, boolean known, String name, double carbs, double protein, double fat,
                            double energy, double portionGrams, AgreementFlag flag) {
        this(modelLabel, known, name, carbs, protein, fat, energy, portionGrams, flag, null);
    }

    /** An answer the model is sure of ({@link AgreementFlag#GREEN}). */
    public FoodLookupAnswer(String modelLabel, boolean known, String name, double carbs, double protein, double fat,
                            double energy, double portionGrams) {
        this(modelLabel, known, name, carbs, protein, fat, energy, portionGrams, AgreementFlag.GREEN);
    }

    /** This answer for a unit of the food DB. */
    public FoodLookupAnswer withUnit(String knownUnit) {
        return withUnit(knownUnit, false, null, List.of());
    }

    public FoodLookupAnswer withUnit(String unit, boolean newUnit, String unitPlural, List<String> unitForms) {
        return new FoodLookupAnswer(modelLabel, known, name, carbs, protein, fat, energy, portionGrams, flag, reason,
                                    unit, newUnit, unitPlural, unitForms);
    }

    /** A value of this portion converted to 100 g. */
    public double per100g(double value) {
        return portionGrams > 0 ? value * 100 / portionGrams : 0;
    }
}
