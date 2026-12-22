package pl.diabetes.calculator.service;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.model.response.DayStatistic;
import pl.diabetes.calculator.report.data.FoodPortion;
import pl.diabetes.calculator.report.data.MealEpisode;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DayStatisticsServiceTest {

    private static final ZoneId ZONE = ZoneId.of("Europe/Warsaw");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 7);

    private static long at(LocalDate day, int hour, int minute) {
        return day.atTime(LocalTime.of(hour, minute))
                  .atZone(ZONE)
                  .toInstant()
                  .toEpochMilli();
    }

    /** Carbs entered in AndroidAPS: no food name, no WBT. */
    private static MealEpisode aaps(long start, double carbs) {
        return new MealEpisode(start, carbs, 0, 0, carbs, List.of(), "AAPS", null);
    }

    /** Calculator meal with the foods' energy. */
    private static MealEpisode calculator(long start, double carbs, double wbt, double kcal) {
        FoodPortion f = new FoodPortion("pizza", "pizza", carbs, wbt, 10.0, 10.0, kcal, 60);
        return new MealEpisode(start, carbs, wbt, 180, 0, List.of(f), "kalkulator", "• 1 sztuka pizza");
    }

    @Test
    void carbsEnteredOnlyInAndroidApsCountAsALowerBound() {
        List<MealEpisode> meals = List.of(aaps(at(TODAY, 8, 0), 50),
                                          calculator(at(TODAY, 13, 0), 60, 30, 700));

        DayStatistic today = DayStatisticsService.statistics(meals, ZONE, TODAY)
                                                 .get(0);

        assertThat(today.getName()).isEqualTo("dziś");
        assertThat(today.getMeals()).isEqualTo(2);
        assertThat(today.getEnergy()).isEqualTo(50 * 4 + 700);
        assertThat(today.getCarbs()).isEqualTo(110);
        assertThat(today.getWbtCarbs()).isEqualTo(30);
        assertThat(today.getCarbsWithoutComposition()).isEqualTo(50);
        assertThat(today.isEnergyLowerBound()).isTrue();
    }

    @Test
    void daysAreLocalDaysUpToTheLastMinute() {
        // 23:59:30 Warsaw time is still the same day; 00:10 belongs to the next one
        long lastMinute = at(TODAY.minusDays(1), 23, 59) + 30_000;
        List<MealEpisode> meals = List.of(aaps(lastMinute, 20), aaps(at(TODAY, 0, 10), 10));

        List<DayStatistic> s = DayStatisticsService.statistics(meals, ZONE, TODAY);

        assertThat(s.get(0)
                    .getCarbs()).isEqualTo(10);
        assertThat(s.get(1)
                    .getName()).isEqualTo("2026-12-06");
        assertThat(s.get(1)
                    .getCarbs()).isEqualTo(20);
    }

    @Test
    void extendedCarbsSentAtHalfStandForTwentyKcalPerGram() {
        List<MealEpisode> meals = List.of(new MealEpisode(at(TODAY.minusDays(1), 12, 0), 100, 20, 240, 0, List.of(),
                                                          "kalkulator", null));

        List<DayStatistic> s = DayStatisticsService.statistics(meals, ZONE, TODAY, at -> 20.0);

        assertThat(s.get(1)
                    .getEnergy()).isEqualTo(100 * 4 + 20 * 20);
    }

    @Test
    void theFullWbtFromTheNoteBeatsTheKcalPerGramEstimate() {
        List<MealEpisode> meals = List.of(new MealEpisode(at(TODAY.minusDays(1), 12, 0), 100, 19, 300, 0, List.of(),
                                                          "kalkulator", "• 1 sztuka stek\n〰 eCarbs 63% z 3,0 WBT"));

        List<DayStatistic> s = DayStatisticsService.statistics(meals, ZONE, TODAY, at -> 20.0);

        assertThat(s.get(1)
                    .getEnergy()).isEqualTo(100 * 4 + 300);
    }

    @Test
    void averageSkipsDaysWithoutMealsAndTodayAndWbtUsesTenKcalPerGram() {
        List<MealEpisode> meals = List.of(new MealEpisode(at(TODAY.minusDays(1), 12, 0), 100, 20, 120, 0, List.of(),
                                                          "kalkulator", null),
                                          aaps(at(TODAY.minusDays(3), 12, 0), 200),
                                          aaps(at(TODAY, 12, 0), 999));

        List<DayStatistic> s = DayStatisticsService.statistics(meals, ZONE, TODAY);
        DayStatistic avg = s.get(s.size() - 1);

        assertThat(s).hasSize(9);
        assertThat(s.get(1)
                    .getEnergy()).isEqualTo(100 * 4 + 20 * 10);
        assertThat(s.get(1)
                    .isEnergyLowerBound()).isFalse();
        assertThat(avg.getName()).isEqualTo("śr. z ostatnich 7 dni");
        assertThat(avg.getDays()).isEqualTo(2);
        assertThat(avg.getEnergy()).isEqualTo((600 + 800) / 2);
        assertThat(avg.isEnergyLowerBound()).isTrue();
    }

    @Test
    void averageWithoutAnyMealIsEmpty() {
        DayStatistic avg = DayStatisticsService.statistics(List.of(), ZONE, TODAY)
                                               .get(8);

        assertThat(avg.getDays()).isZero();
        assertThat(avg.getEnergy()).isZero();
    }

    @Test
    void mealsOfADayAreInTheOrderTheyWereEatenWithTheirFoods() {
        List<MealEpisode> meals = List.of(calculator(at(TODAY, 13, 5), 60, 30, 700),
                                          aaps(at(TODAY, 8, 0), 50),
                                          aaps(at(TODAY.minusDays(1), 20, 0), 10));

        List<DayStatisticsService.DayMeal> day = DayStatisticsService.mealsOfDay(meals, ZONE, TODAY, at -> 10);

        assertThat(day).extracting(DayStatisticsService.DayMeal::time)
                       .containsExactly("08:00", "13:05");
        DayStatisticsService.DayMeal breakfast = day.get(0);
        assertThat(breakfast.carbs()).isEqualTo(50);
        assertThat(breakfast.energy()).isEqualTo(200);
        assertThat(breakfast.energyLowerBound()).isTrue();
        assertThat(breakfast.carbsWithoutComposition()).isEqualTo(50);
        assertThat(breakfast.foods()).isEmpty();
        DayStatisticsService.DayMeal lunch = day.get(1);
        assertThat(lunch.source()).isEqualTo("kalkulator");
        assertThat(lunch.energy()).isEqualTo(700);
        assertThat(lunch.energyLowerBound()).isFalse();
        assertThat(lunch.foods()).containsExactly(new DayStatisticsService.DayMealFood("pizza", 60, 700));
    }

    @Test
    void eachDayRowCarriesItsDateButTheAverageDoesNot() {
        List<DayStatistic> rows = DayStatisticsService.statistics(List.of(), ZONE, TODAY);

        assertThat(rows.get(0).getDate()).isEqualTo("2026-12-07");
        assertThat(rows.get(1).getDate()).isEqualTo("2026-12-06");
        assertThat(rows.get(rows.size() - 1).getDate()).isNull();
    }
}
