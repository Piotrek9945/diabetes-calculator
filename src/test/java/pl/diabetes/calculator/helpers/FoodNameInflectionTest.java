package pl.diabetes.calculator.helpers;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class FoodNameInflectionTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            kompot owocowy                         | kompotu owocowego
            Zupa pomidorowa z makaronem            | Zupy pomidorowej z makaronem
            pierogi ruskie                         | pierogów ruskich
            pieróg z kapustą                       | pieroga z kapustą
            ser biały                              | sera białego
            biały ser                              | białego sera
            chleb żytni razowy                     | chleba żytniego razowego
            płatki owsiane niegotowane             | płatków owsianych niegotowanych
            kotlet mielony smażony                 | kotleta mielonego smażonego
            frytki                                 | frytek
            cukier                                 | cukru
            budyń                                  | budyniu
            miód                                   | miodu
            bułka kajzerka                         | bułki kajzerki
            zupa krem czosnkowy                    | zupy kremu czosnkowego
            mleko 3,2%                             | mleka 3,2%
            baton Chocapic                         | batonu Chocapic
            tort szwarcwaldzki (czarny las)        | tortu szwarcwaldzkiego (czarny las)
            """)
    void genitive(String name, String expected) {
        assertThat(FoodNameInflection.genitive(name)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Kinder Bueno mini
            kakao
            awokado
            leczo
            kiwi
            Wedel czekolada gorzka 64%
            dodany ręcznie z (nawiasem
            """)
    void unknownOrIndeclinableNamesStayAsTheyAre(String name) {
        assertThat(FoodNameInflection.genitive(name)).isEqualTo(name);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            mały | kromka     | mała
            mały | kromki     | małe
            duży | plaster    | duży
            duży | plastry    | duże
            duży | opakowanie | duże
            mały | sztuka     | mała
            duży | sztuki     | duże
            mały | porcja     | mała
            """)
    void sizeAgreesWithTheUnit(String adjective, String unit, String expected) {
        assertThat(FoodNameInflection.agreeingAdjective(adjective, unit)).isEqualTo(expected);
    }

    @org.junit.jupiter.api.Test
    void sizeOfAnUnknownUnitIsNull() {
        assertThat(FoodNameInflection.agreeingAdjective("mały", "g")).isNull();
    }
}
