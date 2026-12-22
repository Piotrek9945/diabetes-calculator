package pl.diabetes.calculator.model;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import pl.diabetes.calculator.BaseTest;
import pl.diabetes.calculator.exception.FoodQueryException;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

@EnableConfigurationProperties
public class FoodQueryExecutorTest extends BaseTest {

    @Autowired
    private FoodQueryExecutor foodQueryExecutor;

    private static Stream<Arguments> checkSingleFoodQueryResult() {
        List<Arguments> arguments = new ArrayList<>();

        // case: equal names
        arguments.add(Arguments.of(new Query("20 g chleb biały"), new Result(20d, "g", "Chleb")));

        // case: different last two letters
        arguments.add(Arguments.of(new Query("20 g frytek"), new Result(20d, "g", "frytki")));

        // case: part of multi word name
        arguments.add(Arguments.of(new Query("20 g kopiec"), new Result(20d, "g", "Kopiec kreta")));

        // case: no unit, should be interpreted 'sztuka', also complex name (with slashes), also spaces added
        arguments.add(Arguments.of(new Query(" 1   bułka "), new Result(1d, "sztuka", "bułka kajzerka")));

        // case: regression test (collision with apple juice)
        arguments.add(Arguments.of(new Query("1 jabłko"), new Result(1d, "sztuka", "jabłko")));

        // case: no unit, should be interpreted 'sztuka'
        arguments.add(Arguments.of(new Query("3 orzechy brazylijskie"),
                                   new Result(3d, "sztuka", "orzech brazylijski")));

        // case: no count and unit, should be interpreted 'sztuka'
        arguments.add(Arguments.of(new Query("orzech brazylijski"), new Result(1d, "sztuka", "orzech brazylijski")));

        // case: no count and unit, should be interpreted 'porcja'
        arguments.add(Arguments.of(new Query("barszcz ukraiński"), new Result(1d, "porcja", "barszcz ukraiński")));

        // case: replaced words orded
        arguments.add(Arguments.of(new Query("brazylijski orzech"), new Result(1d, "sztuka", "orzech brazylijski")));

        // case: jajko
        arguments.add(Arguments.of(new Query("jajko"), new Result(1d, "sztuka", "jajko")));

        arguments.add(Arguments.of(new Query("pół bułki"), new Result(0.5, "sztuka", "bułka kajzerka")));

        arguments.add(Arguments.of(new Query("połowa bułki"), new Result(0.5, "sztuka", "bułka kajzerka")));

        arguments.add(Arguments.of(new Query("duża połowa bułki"), new Result(0.6, "sztuka", "bułka kajzerka")));

        arguments.add(Arguments.of(new Query("mała bułka"), new Result(0.8, "sztuka", "bułka kajzerka")));

        arguments.add(Arguments.of(new Query("duża bułka"), new Result(1.2, "sztuka", "bułka kajzerka")));

        arguments.add(Arguments.of(new Query("trzy małe bułki"), new Result(0.8 * 3, "sztuka", "bułka kajzerka")));

        arguments.add(Arguments.of(new Query("trzy duże bułki"), new Result(1.2 * 3, "sztuka", "bułka kajzerka")));

        arguments.add(Arguments.of(new Query("trzy sztuki duże bułki"), new Result(1.2 * 3, "sztuka", "bułka kajzerka")));

        arguments.add(Arguments.of(new Query("trzy duże sztuki bułki"), new Result(1.2 * 3, "sztuka", "bułka kajzerka")));

        // duża łyżka should result in count modifier = 1
        arguments.add(Arguments.of(new Query("2 duże łyżki śmietany"), new Result(2d, "łyżka", "śmietana")));

        // mała łyżeczka should result in count modifier = 1
        arguments.add(Arguments.of(new Query("2 małe łyżeczki dżem truskawkowy"),
                                   new Result(2d, "łyżeczka", "dżem truskawkowy wysokosłodzony")));

        arguments.add(Arguments.of(new Query("70% sztuki bułki"), new Result(0.7, "sztuka", "bułka kajzerka")));

        arguments.add(Arguments.of(new Query("1% sztuki bułki"), new Result(0.01, "sztuka", "bułka kajzerka")));

        arguments.add(Arguments.of(new Query("120% sztuki bułki"), new Result(1.2, "sztuka", "bułka kajzerka")));

        arguments.add(Arguments.of(new Query("bułka duża"), new Result(1.2, "sztuka", "bułka kajzerka")));

        arguments.add(Arguments.of(new Query("dwie kostki czekolada gorzka"),
                                   new Result(2.0, "kostka", "czekolada gorzka")));

        arguments.add(Arguments.of(new Query("2 sztuka gołąbek z ryżem oraz mięsem"),
                                   new Result(2.0, "sztuka", "gołąbek z ryżem mięsem")));

        arguments.add(Arguments.of(new Query("łyżeczkę kukurydzy"),
                                   new Result(1.0, "łyżeczka", "kukurydza konserwowa")));

        arguments.add(Arguments.of(new Query("garść chipsów"), new Result(1.0, "garść", "chipsy")));

        // no count: one of the closest food, a unit other than grams first (here a spoon), the size applied
        arguments.add(Arguments.of(new Query("duża marchewka zasmażana"),
                                   new Result(1.2, "łyżka", "marchewka zasmażana")));

        // several foods match: the closest one (all words of its name), not a list of options
        arguments.add(Arguments.of(new Query("2 kostki czekolady gorzkiej"),
                                   new Result(2.0, "kostka", "czekolada gorzka")));

        // a count without a unit of a food not counted in pieces: its own unit, never grams
        arguments.add(Arguments.of(new Query("jedna chleba"), new Result(1.0, "kromka", "Chleb")));

        return arguments.stream();
    }

    private static Stream<Arguments> checkNothingFoodQueryResult() {
        List<Arguments> arguments = new ArrayList<>();

        // case: posiłek z krótkim wyrazem
        arguments.add(Arguments.of(new Query("100 g abcde f ")));

        return arguments.stream();
    }

    private static Stream<Arguments> checkMultipleFoodQueryResult() {
        List<Arguments> arguments = new ArrayList<>();

        arguments.add(Arguments.of(new Query("20 g chleb biały i 10 g chleb biały"),
                                   List.of(new Result(20d, "g", "Chleb"), new Result(10d, "g", "Chleb"))));

        arguments.add(Arguments.of(new Query("3 pierogi ruskie i 2 łyżki śmietany"),
                                   List.of(new Result(3d, "sztuka", "pieróg ruski"),
                                           new Result(2d, "łyżka", "śmietana"))));

        return arguments.stream();
    }

    @Test
    void checkFindFoodItem() throws FoodQueryException {
        // should find food item regardless of letter case
        FoodQueryResult result = foodQueryExecutor.executeQuery("3 G MiÓd")
                                                  .get(0);
        FoodItem foodItem = result.getItems()
                                  .stream()
                                  .filter(item -> item.getUnit()
                                                      .equals("g"))
                                  .findFirst()
                                  .get();
        assertThat(foodItem.getName()).isEqualTo("miód");
        assertThat(foodItem.getUnit()).isEqualTo("g");
        assertThat(foodItem.getPortion()).isEqualTo(100);

        // when food name not found
        FoodQueryResult emptyResult = foodQueryExecutor.executeQuery("3 g abcdef")
                                                       .get(0);
        assertThat(emptyResult.getCount()).isNull();
        assertThat(emptyResult.getItems()).isEmpty();
        assertThat(emptyResult.getType()).isEqualTo(FoodQueryResultType.NOTHING);
    }

    @ParameterizedTest
    @MethodSource("checkSingleFoodQueryResult")
    void checkSingleFoodQueryResult(Query query, Result expectedResult) throws FoodQueryException {
        FoodQueryResult result = foodQueryExecutor.executeQuery(query.query())
                                                  .get(0);
        assertSingleFood(result, expectedResult);
    }

    @ParameterizedTest
    @MethodSource("checkMultipleFoodQueryResult")
    void checkMultipleFoodQueryResult(Query query, List<Result> expectedResults) throws FoodQueryException {
        List<FoodQueryResult> results = foodQueryExecutor.executeQuery(query.query());
        assertThat(results.size()).isEqualTo(expectedResults.size());
        for (int i = 0; i < results.size(); i++) {
            FoodQueryResult result = results.get(i);
            Result expectedResult = expectedResults.get(i);
            assertThat(result.getCount() * SingleFoodQueryResult.getCountMultiplier(result.getCountModifier())).isEqualTo(
                    expectedResult.count());
            assertThat(result.getItems()).hasSize(1);
            assertThat(result.getType()).isEqualTo(FoodQueryResultType.MULTIPLE);

            FoodItem foodItem = result.getItems()
                                      .get(0);
            assertThat(foodItem.getName()).isEqualTo(expectedResult.name());
            assertThat(foodItem.getUnit()).isEqualTo(expectedResult.unit());
        }
    }

    private void assertSingleFood(FoodQueryResult result, Result expectedResult) {
        assertThat(result.getCount() * SingleFoodQueryResult.getCountMultiplier(result.getCountModifier())).isEqualTo(
                expectedResult.count());
        assertThat(result.getItems()).hasSize(1);
        assertThat(result.getType()).isEqualTo(FoodQueryResultType.SINGLE);

        FoodItem foodItem = result.getItems()
                                  .get(0);
        assertThat(foodItem.getName()).isEqualTo(expectedResult.name());
        assertThat(foodItem.getUnit()).isEqualTo(expectedResult.unit());
    }

    @ParameterizedTest
    @MethodSource("checkNothingFoodQueryResult")
    void checkNothingFoodQueryResult(Query query) throws FoodQueryException {
        FoodQueryResult result = foodQueryExecutor.executeQuery(query.query())
                                                  .get(0);
        assertThat(result.getCount()).isNull();
        assertThat(result.getType()).isNotEqualTo(FoodQueryResultType.SINGLE);
        assertThat(result.getType()).isNotEqualTo(FoodQueryResultType.MULTIPLE);
    }

    private record Query(String query) {
    }

    private record Result(Double count, String unit, String name) {
    }
}
