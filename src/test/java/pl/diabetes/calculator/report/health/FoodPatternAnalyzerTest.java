package pl.diabetes.calculator.report.health;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.report.data.FoodPortion;
import pl.diabetes.calculator.report.data.MealEpisode;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FoodPatternAnalyzerTest {

    private static final ZoneId ZONE = ZoneId.of("Europe/Warsaw");
    private static final LocalDate FROM = LocalDate.of(2026, 9, 1);

    private static MealEpisode meal(LocalDate day, FoodPortion... foods) {
        long start = day.atTime(12, 0)
                        .atZone(ZONE)
                        .toInstant()
                        .toEpochMilli();
        return new MealEpisode(start, 30, 0, 0, 0, List.of(foods), "kalkulator", null);
    }

    private static FoodPortion food(String name, Double kcal, Double protein) {
        return new FoodPortion(name, FoodPortion.key(name), 10.0, 0.0, 1.0, protein, kcal, 50);
    }

    @Test
    void countsDaysPerWeekKcalShareAbsentGroupsAndCoverage() {
        List<MealEpisode> meals = new ArrayList<>();
        for (int d = 0; d < 14; d++) {
            LocalDate day = FROM.plusDays(d);
            meals.add(meal(day, food("chleb razowy", 200.0, 6.0), food("jogurt naturalny", 100.0, 5.0)));
            if (d % 7 == 0) {
                meals.add(meal(day, food("łosoś pieczony", 300.0, 25.0)));
            }
        }
        // a meal without food names (AAPS) and an unknown food
        meals.add(new MealEpisode(FROM.atTime(18, 0)
                                      .atZone(ZONE)
                                      .toInstant()
                                      .toEpochMilli(), 20, 0, 0, 20, List.of(), "AAPS", null));
        meals.add(meal(FROM.plusDays(1), food("xyz", null, null)));

        FoodPatternAnalyzer.FoodPatterns p = FoodPatternAnalyzer.analyze(meals, ZONE, FROM, FROM.plusDays(13));

        assertThat(p.daysWithMeals()).isEqualTo(14);
        assertThat(p.meals()).isEqualTo(18);
        assertThat(p.mealsWithFoodNames()).isEqualTo(17);
        assertThat(p.coveragePct()).isEqualTo(94);
        assertThat(p.groups()).extracting(FoodPatternAnalyzer.GroupStat::code)
                              .startsWith("DAIRY", "WHOLE_GRAINS")
                              .contains("FISH");
        FoodPatternAnalyzer.GroupStat fish = p.groups()
                                              .stream()
                                              .filter(g -> g.code()
                                                            .equals("FISH"))
                                              .findFirst()
                                              .orElseThrow();
        assertThat(fish.daysPerWeek()).isEqualTo(1.0);
        // 600 of 4200 + 600 kcal
        assertThat(fish.kcalSharePct()).isEqualTo(13);
        assertThat(fish.examples()).containsExactly("łosoś pieczony");
        assertThat(p.absentGroups()).contains("warzywa", "owoce", "strączki i soja")
                                    .doesNotContain("ryby i owoce morza");
        assertThat(p.unclassified()).extracting(FoodPatternAnalyzer.NameCount::name)
                                    .containsExactly("xyz");
        assertThat(p.confidence()).isEqualTo("niska");
    }

    @Test
    void confidenceNeedsCoverageAndDays() {
        assertThat(FoodPatternAnalyzer.confidence(80, 60)).isEqualTo("wysoka");
        assertThat(FoodPatternAnalyzer.confidence(80, 30)).isEqualTo("średnia");
        assertThat(FoodPatternAnalyzer.confidence(30, 90)).isEqualTo("niska");
        assertThat(FoodPatternAnalyzer.confidence(null, 0)).isEqualTo("niska");
    }

    @Test
    void mealsOutsideTheWindowAreIgnored() {
        List<MealEpisode> meals = List.of(meal(FROM.minusDays(1), food("łosoś", 300.0, 25.0)),
                                          meal(FROM, food("jabłko", 50.0, 0.0)));

        FoodPatternAnalyzer.FoodPatterns p = FoodPatternAnalyzer.analyze(meals, ZONE, FROM, FROM.plusDays(29));

        assertThat(p.meals()).isEqualTo(1);
        assertThat(p.absentGroups()).contains("ryby i owoce morza");
    }
}
