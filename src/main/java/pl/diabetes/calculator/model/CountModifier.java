package pl.diabetes.calculator.model;

import pl.diabetes.calculator.helpers.FoodNameInflection;

/** The size said with a count ("mała kromka", "duże jabłka"): small 0.8, normal 1, big 1.2 of the food's values. */
public enum CountModifier {
    SMALL("małe", "mały"), NORMAL("", null), BIG("duże", "duży");

    /** The word when the unit is not in the dictionary ("g"). */
    public final String label;
    /** Base form of the size adjective; null for a normal portion. */
    private final String adjective;

    CountModifier(String label, String adjective) {
        this.label = label;
        this.adjective = adjective;
    }

    public String getLabel() {
        return label;
    }

    /** The size word agreeing with the unit as written: "mała" kromka, "małe" kromki, "mały" plaster; "" for normal. */
    public String labelFor(String unitWord) {
        if (adjective == null) {
            return "";
        }
        String agreeing = FoodNameInflection.agreeingAdjective(adjective, unitWord);
        return agreeing != null ? agreeing : label;
    }
}
