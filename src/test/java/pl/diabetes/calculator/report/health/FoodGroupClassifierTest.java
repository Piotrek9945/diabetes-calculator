package pl.diabetes.calculator.report.health;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.report.data.FoodPortion;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static pl.diabetes.calculator.report.health.FoodGroup.*;

class FoodGroupClassifierTest {

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "łosoś wędzony; FISH",
            "Śledź w oleju; FISH",
            "masło orzechowe; NUTS_SEEDS",
            "serce wieprzowe; OFFAL RED_MEAT",
            "deser czekoladowy; SWEETS",
            "fasolka szparagowa; VEGETABLES",
            "fasola czerwona; LEGUMES",
            "chleb razowy; WHOLE_GRAINS",
            "bułka pszenna; REFINED_GRAINS",
            "kanapka z szynką i serem; REFINED_GRAINS PROCESSED_MEAT DAIRY",
            "płatki owsiane; WHOLE_GRAINS",
            "jogurt naturalny; DAIRY",
            "mleko owsiane; ''",
            "jajecznica; EGGS",
            "pierś z kurczaka; POULTRY",
            "kotlet z kurczaka; POULTRY",
            "kotlet schabowy; RED_MEAT",
            "szpinak; VEGETABLES LEAFY_GREENS",
            "ziemniaki gotowane; POTATOES",
            "jabłko; FRUIT",
            "sok pomarańczowy; SUGARY_DRINKS",
            "Coca-Cola Zero; ''",
            "kasza gryczana; WHOLE_GRAINS",
            "kasza manna; REFINED_GRAINS",
            "ryż brązowy; WHOLE_GRAINS",
            "ryż biały; REFINED_GRAINS",
            "pizza; REFINED_GRAINS",
            "hummus; LEGUMES",
            "pestki dyni; NUTS_SEEDS VEGETABLES",
            "ser żółty; DAIRY",
            "kabanosy; PROCESSED_MEAT",
            "banan; FRUIT",
            "pomidor; VEGETABLES",
            "tuńczyk w sosie własnym; FISH",
            "lody waniliowe; SWEETS",
            "owoce morza; FISH",
            "xyz; ''"})
    void classifiesPolishFoodNames(String name, String groups) {
        Set<FoodGroup> expected = EnumSet.noneOf(FoodGroup.class);
        if (!groups.isBlank()) {
            Arrays.stream(groups.split(" "))
                  .map(FoodGroup::valueOf)
                  .forEach(expected::add);
        }

        assertThat(FoodGroupClassifier.classify(name)).as(name)
                                                      .isEqualTo(expected);
    }

    @Test
    void usesTheFoodDbCategoryWhenTheNameSaysNothing() {
        FoodPortion food = new FoodPortion("Bobovita danie", "bobovita danie", 10.0, 0.0, 1.0, 2.0, 60.0, 50,
                                           "Ryby / gotowe");

        assertThat(FoodGroupClassifier.classify(food)).containsExactly(FISH);
    }
}
