package pl.diabetes.calculator.report.data;

import org.assertj.core.data.Offset;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;
import pl.diabetes.calculator.model.entity.MealHistory;
import pl.diabetes.calculator.model.FoodQueryResult;
import pl.diabetes.calculator.model.CountModifier;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.report.ReportFixture;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MealEpisodeBuilderTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 1);

    @Test
    void groupsCalculatorFoodsAndAttachesLaterWbtEntry() {
        ReportFixture f = new ReportFixture(DAY, 1);
        f.carbs(f.at(DAY, 22, 2), 6, "3 sztuki parówki")
         .carbs(f.at(DAY, 22, 6), 30, "5 sztuki Pryncypałki")
         .carbs(f.at(DAY, 22, 21), 6, "1 sztuka Pryncypałki")
         .extendedCarbs(f.at(DAY, 22, 31), 57, 430,
                        "• 3 sztuki parówki\r\n• 5 sztuki Pryncypałki\r\n• 1 sztuka Pryncypałki");

        List<MealEpisode> meals = f.build()
                                   .meals();

        assertThat(meals).hasSize(1);
        MealEpisode meal = meals.get(0);
        assertThat(meal.immediateCarbs()).isEqualTo(42);
        assertThat(meal.extendedCarbs()).isEqualTo(57);
        assertThat(meal.extendedMinutes()).isEqualTo(430);
        assertThat(meal.foods()).extracting(FoodPortion::name)
                                .containsExactly("parówki", "Pryncypałki");
        assertThat(meal.source()).isEqualTo("kalkulator");
    }

    @Test
    void skipsDuplicatedWbtUploadAndKeepsNextMealSeparate() {
        ReportFixture f = new ReportFixture(DAY, 1);
        f.carbs(f.at(DAY, 10, 0), 15, "1 kromka chleb żytni razowy")
         .extendedCarbs(f.at(DAY, 10, 29), 2, 101, "• 1 kromka chleb żytni razowy")
         .extendedCarbs(f.at(DAY, 11, 13), 2, 101, "• 1 kromka chleb żytni razowy")
         .carbs(f.at(DAY, 14, 0), 28, "1 sztuka banan");

        List<MealEpisode> meals = f.build()
                                   .meals();

        assertThat(meals).hasSize(2);
        assertThat(meals.get(0)
                        .extendedCarbs()).isEqualTo(2);
        assertThat(meals.get(1)
                        .foods()).extracting(FoodPortion::name)
                                 .containsExactly("banan");
    }

    @Test
    void carbsWithoutFoodNameAreShownSeparately() {
        // real case of 2026-12-02: 45 g typed in AAPS, then 2 cookies from the calculator 5 min later
        ReportFixture f = new ReportFixture(DAY, 1);
        f.carbs(f.at(DAY, 13, 12), 45, "")
         .carbs(f.at(DAY, 13, 17), 18, "2 sztuki ciastko hit")
         .carbs(f.at(DAY, 13, 20), 30, "1 brak jednostki dodany ręcznie");

        MealEpisode meal = f.build()
                            .meals()
                            .get(0);

        assertThat(meal.immediateCarbs()).isEqualTo(93);
        assertThat(meal.unknownCarbs()).isEqualTo(75);
        assertThat(meal.foodLabels()).containsExactly("ciastko hit", "bez składu 75 g");
        assertThat(meal.hasComposition()).isFalse();
    }

    @Test
    void parsesPhotoNotesWithoutUnitAndUserInfo() {
        List<FoodPortion> foods = MealEpisodeBuilder.fromNote(
                "1 brak jednostki 📷 pierogi ruskie, skwarki ze słoniną, śmietana 18%; Info od użytkownika: "
                        + "8 pierogów\n0,5 sztuki kebab pita mieszany\n1 brak jednostki dodany ręcznie");

        assertThat(foods).extracting(FoodPortion::name)
                         .containsExactly("pierogi ruskie, skwarki ze słoniną, śmietana 18%", "kebab pita mieszany");
    }

    @Test
    void sizeWordOfTheNoteIsNotPartOfTheName() {
        assertThat(MealEpisodeBuilder.fromNote("• 1 mała kromka chleb\n• 2 duże sztuki jabłko\n• 3 łyżki śmietana"))
                .extracting(FoodPortion::name)
                .containsExactly("chleb", "jabłko", "śmietana");
    }

    @Test
    void marksPhotoMeals() {
        ReportFixture f = new ReportFixture(DAY, 1);
        f.carbs(f.at(DAY, 20, 12), 32, "1 brak jednostki 📷 filet w sosie, ziemniaki, surówka");

        assertThat(f.build()
                    .meals()
                    .get(0)
                    .source()).isEqualTo("zdjęcie");
    }

    /** 1 kromka chleba (15 g carbs, 80 kcal, 1 g fat, 3 g protein) added as a small, normal or big one. */
    private static MealHistory slice(CountModifier modifier) {
        FoodItem item = new FoodItem();
        item.set_id("chleb");
        item.setName("chleb");
        item.setPortion(1);
        item.setUnit("kromka");
        item.setCarbs(15.0);
        item.setEnergy(80);
        item.setFat(1);
        item.setProtein(3);
        MealHistory row = new MealHistory(new SingleFoodQueryResult(new FoodQueryResult(modifier, 1.0, item, false)));
        row.setDate(java.time.LocalDateTime.of(2026, 12, 21, 20, 0));
        return row;
    }

    /** A small or big portion scales kcal, fat and protein of the reports and day statistics like the carbs. */
    @ParameterizedTest
    @CsvSource({"SMALL, 64, 0.8, 2.4", "NORMAL, 80, 1.0, 3.0", "BIG, 96, 1.2, 3.6"})
    void portionFollowsTheSmallOrBigSize(CountModifier modifier, double kcal, double fat, double protein) {
        FoodPortion portion = MealEpisodeBuilder.toPortion(slice(modifier));

        assertThat(portion.energy()).isCloseTo(kcal, Offset.offset(0.001));
        assertThat(portion.fat()).isCloseTo(fat, Offset.offset(0.001));
        assertThat(portion.protein()).isCloseTo(protein, Offset.offset(0.001));
    }
}
