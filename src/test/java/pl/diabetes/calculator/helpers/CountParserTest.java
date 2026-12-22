package pl.diabetes.calculator.helpers;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import pl.diabetes.calculator.BaseTest;
import pl.diabetes.calculator.model.PreparedText;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

public class CountParserTest extends BaseTest {

    private static Stream<Arguments> provideParseCountFromRequest() {
        return Stream.of(Arguments.of("jedna", 1d),
                         Arguments.of("jeden", 1d),
                         Arguments.of("jedno", 1d),
                         Arguments.of("1", 1d),
                         Arguments.of("dwie", 2d),
                         Arguments.of("dwa", 2d),
                         Arguments.of("2", 2d),
                         Arguments.of("3", 3d),
                         Arguments.of("trzy", 3d),
                         Arguments.of("4", 4d),
                         Arguments.of("cztery", 4d),
                         Arguments.of("pięć", 5d),
                         Arguments.of("sześć", 6d),
                         Arguments.of("siedem", 7d),
                         Arguments.of("osiem", 8d),
                         Arguments.of("dziewięć", 9d));
    }

    @ParameterizedTest
    @MethodSource("provideParseCountFromRequest")
    public void checkParseCountFromRequest(String count, Double expected) {
        List<String> words = Arrays.asList(new PreparedText(count).get()
                                                                  .split(" "));
        assertThat(CountParser.parseCount(words)).isEqualTo(expected);
    }
}
