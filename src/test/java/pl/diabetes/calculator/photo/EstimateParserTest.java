package pl.diabetes.calculator.photo;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EstimateParserTest {

    static String item(String name, int carbsMin, int carbsMax, int fat, int protein, int kcalMin, int kcalMax) {
        return """
                {"name":"%s","weightGrams":100,"carbsMin":%d,"carbsMax":%d,"fatMin":%d,"fatMax":%d,\
                "proteinMin":%d,"proteinMax":%d,"kcalMin":%d,"kcalMax":%d}"""
                .formatted(name, carbsMin, carbsMax, fat, fat, protein, protein, kcalMin, kcalMax);
    }

    static String answer(String confidence, String remarks, String... items) {
        return "{\"items\":[" + String.join(",", items) + "],\"confidence\":\"" + confidence + "\",\"remarks\":\""
                + remarks + "\"}";
    }

    @Test
    void rangesBecomeRoundedMeanAndTotalsAreSummed() {
        ModelEstimate estimate = EstimateParser.parse("Claude", answer("high", "",
                                                                       item("Chleb Biały ", 20, 25, 6, 3, 140, 160),
                                                                       item("sałatka jarzynowa", 3, 3, 1, 1, 25, 25)));

        assertThat(estimate.modelLabel()).isEqualTo("Claude");
        assertThat(estimate.items()).extracting(ModelEstimate.Item::name).containsExactly("chleb biały", "sałatka jarzynowa");
        assertThat(estimate.items().get(0).carbs()).isEqualTo(23); // 22.5 rounds half up
        assertThat(estimate.carbs()).isEqualTo(26);
        assertThat(estimate.fat()).isEqualTo(7);
        assertThat(estimate.protein()).isEqualTo(4);
        assertThat(estimate.energy()).isEqualTo(175);
        assertThat(estimate.confidence()).isEqualTo(ModelEstimate.Confidence.HIGH);
    }

    @Test
    void readsTheQuestionAndToleratesItsAbsence() {
        String withQuestion = answer("low", "", item("sos", 5, 5, 0, 0, 20, 20))
                .replace("\"remarks\":\"\"}", "\"remarks\":\"\",\"question\":\" Czy sos jest słodki? \"}");

        assertThat(EstimateParser.parse("X", withQuestion).question()).isEqualTo("Czy sos jest słodki?");
        assertThat(EstimateParser.parse("X", answer("low", "", item("sos", 5, 5, 0, 0, 20, 20))).question()).isEmpty();
    }

    @Test
    void unknownConfidenceIsTreatedAsLow() {
        ModelEstimate estimate = EstimateParser.parse("X", answer("???", "", item("ryż", 30, 30, 0, 3, 135, 135)));

        assertThat(estimate.confidence()).isEqualTo(ModelEstimate.Confidence.LOW);
    }

    @Test
    void rejectsNonJson() {
        assertThatThrownBy(() -> EstimateParser.parse("X", "Na zdjęciu widać chleb"))
                .isInstanceOf(EstimationException.class)
                .hasMessageContaining("nie jest JSON");
    }

    @Test
    void rejectsMissingField() {
        String json = "{\"items\":[{\"name\":\"ryż\",\"weightGrams\":100,\"carbsMin\":30}],\"confidence\":\"high\",\"remarks\":\"\"}";

        assertThatThrownBy(() -> EstimateParser.parse("X", json)).isInstanceOf(EstimationException.class)
                                                                 .hasMessageContaining("carbsMax");
    }

    @Test
    void rejectsNegativeValues() {
        assertThatThrownBy(() -> EstimateParser.parse("X", answer("high", "", item("ryż", -5, 30, 0, 3, 135, 135))))
                .isInstanceOf(EstimationException.class)
                .hasMessageContaining("ujemna");
    }

    @Test
    void rejectsEmptyItemsWithRemarks() {
        assertThatThrownBy(() -> EstimateParser.parse("X", answer("low", "na zdjęciu jest kot")))
                .isInstanceOf(EstimationException.class)
                .hasMessage("nie rozpoznano jedzenia na zdjęciu (na zdjęciu jest kot)");
    }

    @Test
    void rejectsCarbsInconsistentWithEnergy() {
        // 100 g carbs = 400 kcal, but only 150 kcal stated
        assertThatThrownBy(() -> EstimateParser.parse("X", answer("high", "", item("ciasto", 100, 100, 0, 0, 150, 150))))
                .isInstanceOf(EstimationException.class)
                .hasMessageContaining("niespójna");
    }

    @Test
    void allowsEnergyAboveMacrosForAlcohol() {
        ModelEstimate estimate = EstimateParser.parse("X", answer("high", "", item("wino", 4, 4, 0, 0, 120, 120)));

        assertThat(estimate.energy()).isEqualTo(120);
    }

    @Test
    void rejectsImplausibleAmounts() {
        assertThatThrownBy(() -> EstimateParser.parse("X", answer("high", "", item("ryż", 5000, 5000, 0, 0, 20000, 20000))))
                .isInstanceOf(EstimationException.class)
                .hasMessageContaining("nieprawdopodobne");
    }
}
