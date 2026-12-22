package pl.diabetes.calculator.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import pl.diabetes.calculator.BaseTest;
import pl.diabetes.calculator.Helper;
import pl.diabetes.calculator.cache.DuplicateMealGuard;
import pl.diabetes.calculator.config.WbtEcarbsProperties;
import pl.diabetes.calculator.model.request.QueryRequest;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

public class FoodQueryControllerTest extends BaseTest {

    @Autowired
    FoodQueryController controller;

    @Autowired
    DuplicateMealGuard duplicateMealGuard;

    @Autowired
    WbtEcarbsProperties wbtEcarbs;

    private static final Pattern ECARBS_LINE = Pattern.compile("〰 Rozłożone (\\d+) g \\((\\d+)% z ([\\d.]+) WBT\\)");

    private static Stream<Arguments> checkSingleFoodQueryResultMessage() {
        List<Arguments> arguments = new ArrayList<>();

        // case: count with grams with spaces
        arguments.add(Arguments.of(" 30  g  miód ", """
                ✅ Dodano posiłek
                Podaj: 💉 4.6 IU
                
                Lista posiłków od ostatniego bolusa:
                • 30 g miodu
                🌾 WW: 2.4
                """));

        // case: jedna sztuka
        arguments.add(Arguments.of("orzech brazylijski", """
                ✅ Dodano posiłek
                Lista posiłków od ostatniego bolusa:
                • 1 sztuka orzecha brazylijskiego
                🥩 WBT: 0.3
                """));

        // case: 3 sztuki without unit
        arguments.add(Arguments.of("3 orzechy brazylijskie", """
                ✅ Dodano posiłek
                Lista posiłków od ostatniego bolusa:
                • 3 sztuki orzecha brazylijskiego
                🥩 WBT: 0.9
                """));

        // case: 3 duże sztuki without unit
        arguments.add(Arguments.of("3 duże jabłka", """
                ✅ Dodano posiłek
                Podaj: 💉 6.9 IU
                
                Lista posiłków od ostatniego bolusa:
                • 3 duże sztuki jabłka
                🌾 WW: 3.6
                """));

        // case: 3 małe sztuki with unit
        arguments.add(Arguments.of("3 małe sztuki jabłka", """
                ✅ Dodano posiłek
                Podaj: 💉 4.6 IU
                
                Lista posiłków od ostatniego bolusa:
                • 3 małe sztuki jabłka
                🌾 WW: 2.4
                """));

        arguments.add(Arguments.of("połowa jabłka", """
                ✅ Dodano posiłek
                Podaj: 💉 1.0 IU
                
                Lista posiłków od ostatniego bolusa:
                • 0.5 sztuki jabłka
                🌾 WW: 0.5
                """));

        arguments.add(Arguments.of("połowa dużego jabłka", """
                ✅ Dodano posiłek
                Podaj: 💉 1.2 IU
                
                Lista posiłków od ostatniego bolusa:
                • 0.5 duże sztuki jabłka
                🌾 WW: 0.6
                """));

        arguments.add(Arguments.of("łyżka sera biały", """
                ✅ Dodano posiłek
                Lista posiłków od ostatniego bolusa:
                • 1 łyżka sera białego
                🌾 WW: 0.1
                🥩 WBT: 0.2
                """));

        arguments.add(Arguments.of("3 łyżki śmietany i 2 pierogi ruskie", """
                ✅ Dodano posiłek
                Podaj: 💉 6.0 IU
                〰 Rozłożone {G} g ({P}% z 1.9 WBT), od +60 min przez 235 min
                
                Lista posiłków od ostatniego bolusa:
                • 2 sztuki pieroga ruskiego
                🌾 WW: 2.8
                🥩 WBT: 0.6
                • 3 łyżki śmietany
                🌾 WW: 0.3
                🥩 WBT: 1.3
                """));

        arguments.add(Arguments.of("3 łyżki śmietany i 2 duże pierogi ruskie", """
                ✅ Dodano posiłek
                Podaj: 💉 7.0 IU
                〰 Rozłożone {G} g ({P}% z 2.0 WBT), od +60 min przez 242 min
                
                Lista posiłków od ostatniego bolusa:
                • 2 duże sztuki pieroga ruskiego
                🌾 WW: 3.4
                🥩 WBT: 0.7
                • 3 łyżki śmietany
                🌾 WW: 0.3
                🥩 WBT: 1.3
                """));

        arguments.add(Arguments.of("3 łyżki śmietany i 2 duże pierogi ruskie", """
                ✅ Dodano posiłek
                Podaj: 💉 7.0 IU
                〰 Rozłożone {G} g ({P}% z 2.0 WBT), od +60 min przez 242 min
                
                Lista posiłków od ostatniego bolusa:
                • 2 duże sztuki pieroga ruskiego
                🌾 WW: 3.4
                🥩 WBT: 0.7
                • 3 łyżki śmietany
                🌾 WW: 0.3
                🥩 WBT: 1.3
                """));

        return arguments.stream();
    }

    @BeforeEach
    void resetDuplicateMealGuard() {
        duplicateMealGuard.reset();
        pl.diabetes.calculator.cache.MealCache.clearMeal();
    }

    @ParameterizedTest
    @MethodSource("checkSingleFoodQueryResultMessage")
    void checkSingleFoodQueryResultMessage(String query, String result) {
        ResponseEntity<String> responseEntity = controller.queryFoodAndAddToMeal(new QueryRequest(query));
        assertThat(responseEntity.getStatusCode()
                                 .value()).isEqualTo(200);
        assertThat(withoutCalculation(responseEntity.getBody())).isEqualToIgnoringWhitespace(
                withEcarbsFromConfiguration(responseEntity.getBody(), result));
    }

    /**
     * The share of the WBT sent as extended carbs is {@code wbt-ecarbs.factor} (it is tuned in application.yml), so the
     * expected text has {P} (percent) and {G} (grams) in the "〰 Rozłożone" line: the percent must be the configured
     * factor, the grams the WBT shown × 10 g × that factor (to within the rounding of the shown WBT).
     */
    private String withEcarbsFromConfiguration(String actual, String expected) {
        if (!expected.contains("{P}")) {
            return expected;
        }
        Matcher m = ECARBS_LINE.matcher(actual);
        assertThat(m.find()).as("the eCarbs line in: " + actual).isTrue();
        long percent = Math.round(wbtEcarbs.getFactor() * 100);
        double wbt = Double.parseDouble(m.group(3));
        assertThat(Integer.parseInt(m.group(2))).isEqualTo((int) percent);
        assertThat((double) Integer.parseInt(m.group(1))).isCloseTo(wbt * 10 * wbtEcarbs.getFactor(),
                                                                    org.assertj.core.data.Offset.offset(1.0));
        return expected.replace("{P}", m.group(2))
                       .replace("{G}", m.group(1));
    }

    @Test
    void sameMealQueriedTwiceWithinOneMinuteIsAddedOnce() {
        ResponseEntity<String> first = controller.queryFoodAndAddToMeal(new QueryRequest("30 g miód"));
        ResponseEntity<String> second = controller.queryFoodAndAddToMeal(new QueryRequest("30 g miodu"));

        assertThat(first.getBody()).startsWith("✅ Dodano posiłek");
        assertThat(second.getStatusCode()
                         .value()).isEqualTo(200);
        assertThat(second.getBody()).isEqualToIgnoringWhitespace("""
                                                                         ❌ Pominięto, ten sam posiłek został dodany mniej niż minutę temu:
                                                                         • 30 g miodu
                                                                         """);
    }

    @Test
    void duplicateMessageListsEveryFoodOfTheMeal() {
        controller.queryFoodAndAddToMeal(new QueryRequest("3 łyżki śmietany i 2 duże pierogi ruskie"));
        ResponseEntity<String> second = controller.queryFoodAndAddToMeal(new QueryRequest(
                "3 łyżki śmietany i 2 duże pierogi ruskie"));

        assertThat(second.getBody()).isEqualToIgnoringWhitespace("""
                                                                         ❌ Pominięto, ten sam posiłek został dodany mniej niż minutę temu:
                                                                         • 3 łyżki śmietany
                                                                         • 2 duże sztuki pieroga ruskiego
                                                                         """);
    }

    @Test
    void differentMealQueriedWithinOneMinuteIsAdded() {
        controller.queryFoodAndAddToMeal(new QueryRequest("30 g miód"));
        ResponseEntity<String> second = controller.queryFoodAndAddToMeal(new QueryRequest("40 g miód"));

        assertThat(second.getBody()).startsWith("✅ Dodano posiłek");
    }

    @Test
    void checkResponseMessageOfNotFoundFood() {
        ResponseEntity<String> responseEntity = controller.queryFoodAndAddToMeal(new QueryRequest("abrakadabra"));

        assertThat(responseEntity.getStatusCode()
                                 .value()).isEqualTo(200);
        assertThat(responseEntity.getBody()).isEqualTo("❓ Nie znaleziono posiłku w bazie danych");
    }

    /** Several foods match ("miód" in teaspoons, grams and spoons): the closest one is added, no list of options. */
    @Test
    void queryMatchingSeveralFoodsAddsTheClosestOne() {
        ResponseEntity<String> responseEntity = controller.queryFoodAndAddToMeal(new QueryRequest(" miód "));

        assertThat(responseEntity.getStatusCode()
                                 .value()).isEqualTo(200);
        assertThat(responseEntity.getBody()).startsWith("✅ Dodano posiłek")
                                            .contains("• 1 łyżeczka miodu")
                                            .doesNotContain("Dostępne opcje");
    }
}
