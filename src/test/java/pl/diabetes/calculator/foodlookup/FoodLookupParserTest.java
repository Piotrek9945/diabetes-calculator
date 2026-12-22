package pl.diabetes.calculator.foodlookup;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.photo.AgreementFlag;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class FoodLookupParserTest {

    /** The values are per 100 g, as the prompt asks; the portion is the weight of one stick. */
    @Test
    void aVerySmallUnitKeepsItsValuesInsteadOfBeingRejected() {
        String json = """
                {"known":true,"name":"pałeczka kukurydziana","carbsPer100g":70,"proteinPer100g":7,"fatPer100g":3,"energyPer100g":380,
                 "portionGrams":0.7,"unit":"sztuka","newUnit":false,"unitPlural":"","unitForms":[],"confidence":"yellow"}""";

        FoodLookupAnswer answer = FoodLookupParser.parse("G3.6 Flash", json,
                                                         FoodLookupRequest.fixed("pałeczka kukurydziana", "sztuka"));

        assertThat(answer.known()).isTrue();
        assertThat(answer.portionGrams()).isEqualTo(0.7);
        assertThat(answer.carbs()).isCloseTo(0.49, within(0.0001));
        assertThat(answer.energy()).isCloseTo(2.66, within(0.0001));
        assertThat(answer.flag()).isEqualTo(AgreementFlag.YELLOW);
    }

    @Test
    void gramsAreTakenAsPerHundredGramsWithoutScaling() {
        String json = """
                {"known":true,"name":"chleb orkiszowy","carbsPer100g":40,"proteinPer100g":8,"fatPer100g":2,"energyPer100g":220,
                 "portionGrams":100,"unit":"g","newUnit":false,"unitPlural":"","unitForms":[],"confidence":"green"}""";

        FoodLookupAnswer answer = FoodLookupParser.parse("G3.6 Flash", json,
                                                         FoodLookupRequest.fixed("chleb orkiszowy", "g"));

        assertThat(answer.portionGrams()).isEqualTo(100);
        assertThat(answer.carbs()).isEqualTo(40);
        assertThat(answer.energy()).isEqualTo(220);
    }

    @Test
    void macrosOverHundredGramsAreRejected() {
        String json = """
                {"known":true,"name":"coś","carbsPer100g":80,"proteinPer100g":30,"fatPer100g":2,"energyPer100g":300,
                 "portionGrams":40,"unit":"sztuka","newUnit":false,"unitPlural":"","unitForms":[],"confidence":"red"}""";

        assertThatThrownBy(() -> FoodLookupParser.parse("G3.6 Flash", json,
                                                        FoodLookupRequest.fixed("coś", "sztuka")))
                .isInstanceOf(FoodLookupException.class)
                .hasMessageContaining("makroskładniki większe niż 100 g");
    }

    @Test
    void silentModelsSayWhyInTheDetails() {
        List<AiFoodLookupService.Attempt> attempts = List.of(
                new AiFoodLookupService.Attempt("G3.6 Flash", null, "nierealna waga porcji: 0.7 g"),
                new AiFoodLookupService.Attempt("G3.5 Lite", null, "przekroczono czas"),
                new AiFoodLookupService.Attempt("Sonnet", null, null));

        assertThat(AiFoodLookupService.failureDetails(attempts))
                .isEqualTo("\r\nSzczegóły: G3.6 Flash: nierealna waga porcji: 0.7 g; G3.5 Lite: przekroczono czas");
        assertThat(AiFoodLookupService.failureDetails(List.of())).isEmpty();
    }
}
