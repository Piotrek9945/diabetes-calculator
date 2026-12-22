package pl.diabetes.calculator.report.health;

import pl.diabetes.calculator.report.data.FoodPortion;

import java.util.EnumSet;
import java.util.Set;

/**
 * Puts a food into {@link FoodGroup}s by keywords on its name and food DB category. A food can be in several groups
 * ("kanapka z szynką i serem": refined grains, processed meat, dairy); an empty set means unknown.
 */
public final class FoodGroupClassifier {

    /** A drink with one of these is not a sugary drink. */
    static final java.util.List<String> NO_SUGAR = java.util.List.of(" zero", " bez cukru", " light", " 0 kcal",
                                                                     " bezcukrow");

    private FoodGroupClassifier() {
    }

    public static Set<FoodGroup> classify(FoodPortion food) {
        String text = food.name() + (food.category() == null ? "" : " " + food.category());
        return classify(text);
    }

    /** Groups of a food name (or name plus category). */
    public static Set<FoodGroup> classify(String name) {
        Set<FoodGroup> groups = EnumSet.noneOf(FoodGroup.class);
        if (name == null || name.isBlank()) {
            return groups;
        }
        // leading and trailing space: every keyword is matched at a word start, "ser " also at the text end
        String text = " " + SupplementSafety.normalize(name) + " ";
        for (FoodGroup g : FoodGroup.values()) {
            String rest = text;
            for (String ex : g.excluded()) {
                rest = rest.replace(" " + ex, " #");
            }
            for (String k : g.keywords()) {
                if (rest.contains(" " + k)) {
                    groups.add(g);
                    break;
                }
            }
        }
        if (groups.contains(FoodGroup.WHOLE_GRAINS)) {
            groups.remove(FoodGroup.REFINED_GRAINS);
        }
        if (groups.contains(FoodGroup.SUGARY_DRINKS)) {
            if (NO_SUGAR.stream()
                        .anyMatch(text::contains)) {
                groups.remove(FoodGroup.SUGARY_DRINKS);
            } else {
                // juice: the fruit's sugar without its fibre
                groups.remove(FoodGroup.FRUIT);
            }
        }
        return groups;
    }
}
