package pl.diabetes.calculator.helpers;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import pl.diabetes.calculator.BaseTest;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

@EnableConfigurationProperties
public class UnitParserTest extends BaseTest {

    private static Stream<Arguments> provideParseUnit() {
        return Stream.of(Arguments.of("sztuk", "sztuka"),
                         Arguments.of("gramów", "g"),
                         Arguments.of("sztuki", "sztuka"),
                         Arguments.of("łyżek", "łyżka"),
                         Arguments.of("gram", "g"),
                         Arguments.of("ml", "g"),
                         // base forms from the dictionary
                         Arguments.of("łyżkę", "łyżka"),
                         Arguments.of("szklankę", "szklanka"),
                         Arguments.of("szklanek", "szklanka"),
                         Arguments.of("plastrów", "plaster"),
                         Arguments.of("paluszków", "paluszek"),
                         // extra forms of the units, also written without Polish letters
                         Arguments.of("gramów", "g"),
                         Arguments.of("ml", "g"),
                         Arguments.of("plasterki", "plaster"),
                         Arguments.of("lyzek", "łyżka"),
                         Arguments.of("szt", "sztuka"));
    }

    @org.junit.jupiter.api.Test
    void wordsThatAreNoUnits() {
        assertThat(UnitParser.parseUnit("chleb")).isEmpty();
        assertThat(UnitParser.parseUnit("jabłko")).isEmpty();
        assertThat(UnitParser.parseUnit("z")).isEmpty();
    }

    @org.junit.jupiter.api.Test
    void pluralFromTheUnits() {
        assertThat(UnitParser.getUnitVersionDependingOnCount(2, "szklanka")).isEqualTo("szklanki");
        assertThat(UnitParser.getUnitVersionDependingOnCount(1, "szklanka")).isEqualTo("szklanka");
        assertThat(UnitParser.getUnitVersionDependingOnCount(3, "kostka")).isEqualTo("kostki");
        assertThat(UnitParser.getUnitVersionDependingOnCount(3, "nieznana")).isEqualTo("nieznana");
    }

    @ParameterizedTest
    @MethodSource("provideParseUnit")
    public void checkParseUnit(String countWithUnitWithName, String expected) {
        assertThat(UnitParser.parseUnit(countWithUnitWithName)
                             .get()).isEqualTo(expected);
    }
}
