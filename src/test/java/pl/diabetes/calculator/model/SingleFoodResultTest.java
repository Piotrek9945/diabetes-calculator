package pl.diabetes.calculator.model;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import pl.diabetes.calculator.BaseTest;
import pl.diabetes.calculator.equivalent.calculator.CarbCalculator;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

public class SingleFoodResultTest extends BaseTest {

    private static Stream<Arguments> provideGetGrams() {
        return Stream.of(Arguments.of(10, 2, 1, 20),
                         Arguments.of(10, 2, 2, 10),
                         Arguments.of(10, 1, 2, 5),
                         Arguments.of(10, 1, 3, 3),
                         Arguments.of(20, 1, 3, 7));
    }

    @ParameterizedTest
    @MethodSource("provideGetGrams")
    public void checkGetGrams(Integer gramsInItem, Integer count, Integer portion, long expected) {
        FoodItem foodItem = new FoodItem();
        foodItem.setPortion(portion);
        foodItem.setCarbs((double) gramsInItem);
        assertThat(Math.round(new CarbCalculator().calculateEquivalent(foodItem, count)
                                                  .getGrams())).isEqualTo(expected);
    }
}
