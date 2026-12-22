package pl.diabetes.calculator.helpers;

import pl.diabetes.calculator.model.entity.FoodUnit;

import java.util.List;
import java.util.Set;

/**
 * The units the food DB starts with (copied once into table {@code food_unit} when it is empty), and the units of the
 * parser until the table is loaded. The extra forms are words the dictionary does not lead back to the unit ("ml",
 * "gramów" for "g", "plasterek" for "plaster") and a few inflected forms, written with their Polish letters.
 */
public final class DefaultFoodUnits {

    private DefaultFoodUnits() {
    }

    public static List<FoodUnit> all() {
        return List.of(new FoodUnit("g", "g", Set.of("gram", "gramy", "gramów", "ml", "mililitr", "mililitry",
                                                      "mililitrów")),
                       new FoodUnit("łyżka", "łyżki", Set.of("łyżek", "łyżkę")),
                       new FoodUnit("łyżeczka", "łyżeczki", Set.of("łyżeczek", "łyżeczkę")),
                       new FoodUnit("sztuka", "sztuki", Set.of("szt", "sztuk")),
                       new FoodUnit("kromka", "kromki", Set.of()),
                       new FoodUnit("porcja", "porcje", Set.of()),
                       new FoodUnit("garść", "garści", Set.of("garście")),
                       new FoodUnit("pasek", "paski", Set.of("pasków")),
                       new FoodUnit("plaster", "plastry", Set.of("plastrów", "plasterek", "plasterki", "plasterków")),
                       new FoodUnit("kostka", "kostki", Set.of()),
                       new FoodUnit("szklanka", "szklanki", Set.of()),
                       new FoodUnit("opakowanie", "opakowania", Set.of()),
                       new FoodUnit("paluszek", "paluszki", Set.of()));
    }
}
