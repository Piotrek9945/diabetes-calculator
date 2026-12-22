package pl.diabetes.calculator.report.data;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.report.metrics.MealImpactAnalyzerAccess;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MealEpisodeWbtTest {

    private static FoodPortion food(Double wbtCarbs) {
        return new FoodPortion("pizza", "pizza", 60.0, wbtCarbs, null, null, null, null);
    }

    @Test
    void wbtComesFromTheFoodsWhateverPartWentToAaps() {
        MealEpisode m = new MealEpisode(0, 60, 20, 360, 0, List.of(food(25.0), food(15.0)), "kalkulator", null, 60);

        assertThat(m.wbt()).isEqualTo(4.0);
    }

    @Test
    void withoutFoodValuesWbtIsExtendedCarbsAtTenGrams() {
        MealEpisode m = new MealEpisode(0, 60, 30, 210, 0, List.of(), "AAPS", null);

        assertThat(m.wbt()).isEqualTo(3.0);
    }

    @Test
    void withoutFoodValuesWbtComesFromTheNoteLine() {
        MealEpisode m = new MealEpisode(0, 5, 19, 300, 0, List.of(), "kalkulator",
                                        "• 1 sztuka stek\n〰 eCarbs 63% z 3,0 WBT", 60);

        assertThat(m.wbt()).isEqualTo(3.0);
        assertThat(MealEpisodeBuilder.fromNote(m.notes())).extracting(FoodPortion::name)
                                                           .containsExactly("stek");
    }

    @Test
    void extendedCarbsCountOnlyForTheirPartInsideFiveHoursAfterTheirStart() {
        // 20 g from +60 min over 360 min: 240 of 360 minutes inside 0-5 h
        MealEpisode m = new MealEpisode(0, 50, 20, 360, 0, List.of(), "kalkulator", null, 60);

        assertThat(MealImpactAnalyzerAccess.logged(m)).isCloseTo(50 + 20 * 240 / 360.0,
                                                                 org.assertj.core.data.Offset.offset(0.001));
    }
}
