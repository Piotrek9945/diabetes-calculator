package pl.diabetes.calculator.injection;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

public class InjectionSelectorTest {

    private static Stream<Object[]> provideNeighborTestCases() {
        return Stream.of(
                new Object[]{3, 3, 5, Set.of(2, 4, 6, 8)},
                new Object[]{3, 3, 1, Set.of(2, 4, 7)},
                new Object[]{5, 6, 15, Set.of(3, 9, 14, 16, 21, 27)},
                new Object[]{5, 6, 18, Set.of(6, 12, 17, 24, 30)}
        );
    }

    @ParameterizedTest
    @MethodSource("provideNeighborTestCases")
    public void testGetNeighbours(int rowNumber, int colNumber, int elementIndex, Set<Integer> expectedNeighbors) {
        //when
        Set<Integer> neighbours = InjectionSelector.getNeighboursInTwoDimensionalMatrix(rowNumber, colNumber, elementIndex);

        //then
        assertThat(neighbours).containsExactlyInAnyOrderElementsOf(expectedNeighbors);
    }

}
