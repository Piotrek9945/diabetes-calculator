package pl.diabetes.calculator.report.health;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SupplementValidatorTest {

    static final LocalDate TODAY = LocalDate.of(2026, 12, 7);

    static HealthAnalysis.SupplementAdvice advice(String name, String nutrient, String status, double amount,
                                                  String unit) {
        return new HealthAnalysis.SupplementAdvice(name, nutrient, status, "forma", "produkt", amount, unit,
                                                   "rano z posiłkiem", "3 miesiące", "ważne", "dane", "forma",
                                                   "dawka", "", "B", "umiarkowane", "", "");
    }

    static NutritionSummary summary(List<NutritionSummary.SupplementView> taken,
                                    List<NutritionSummary.LabValueView> labs) {
        return new NutritionSummary(null, true, taken, List.of(), List.of(), List.of(), labs, List.of());
    }

    static NutritionSummary.SupplementView taking(String name, double dose, String unit) {
        return new NutritionSummary.SupplementView("SUPPLEMENT", name, dose, unit, null, "2026-10-01", null, true, 2,
                                                   "własny", null, null);
    }

    static HealthAnalysis.Nutrition nutrition(HealthAnalysis.SupplementAdvice... items) {
        return new HealthAnalysis.Nutrition("", List.of(), List.of(), List.of(), List.of(), List.of(items),
                                            List.of());
    }

    @Test
    void vitaminDOverTheUpperLimitIsBlocked() {
        var w = SupplementValidator.validate(nutrition(advice("witamina D3", "witamina D", "zacznij teraz", 5000,
                                                              "IU")), summary(List.of(), List.of()), TODAY);

        assertThat(w).singleElement()
                     .satisfies(x -> {
                         assertThat(x.blockDose()).isTrue();
                         assertThat(x.message()).contains("UL 100 µg");
                     });
    }

    @Test
    void doseCountsWithOtherSupplementsOfTheSameNutrient() {
        var ok = SupplementValidator.validate(nutrition(advice("witamina D3", "witamina D", "zacznij teraz", 2000,
                                                               "IU")),
                                              summary(List.of(taking("Multiwitamina z wit D", 2000, "IU")),
                                                      List.of()), TODAY);
        var tooMuch = SupplementValidator.validate(nutrition(advice("witamina D3", "witamina D", "zacznij teraz",
                                                                    2000, "IU")),
                                                   summary(List.of(taking("Multiwitamina z wit D", 4000, "IU")),
                                                           List.of()), TODAY);

        assertThat(ok).isEmpty();
        assertThat(tooMuch).singleElement()
                           .satisfies(x -> assertThat(x.message()).contains("razem z innymi"));
    }

    @Test
    void adviceOnASupplementAlreadyTakenReplacesItsDose() {
        var w = SupplementValidator.validate(nutrition(advice("Vigantoletten", "witamina D", "zmniejsz", 1000, "IU")),
                                             summary(List.of(taking("Vigantoletten D3", 4000, "IU")), List.of()),
                                             TODAY);

        assertThat(w).isEmpty();
    }

    @Test
    void magnesiumOverTheSupplementLimitIsBlocked() {
        var w = SupplementValidator.validate(nutrition(advice("cytrynian magnezu", "magnez", "zacznij teraz", 400,
                                                              "mg")), summary(List.of(), List.of()), TODAY);

        assertThat(w).extracting(SupplementValidator.Warning::blockDose)
                     .containsExactly(true);
    }

    @Test
    void ironNeedsARecentFerritin() {
        var item = advice("żelazo", "żelazo", "zacznij teraz", 30, "mg");
        var old = new NutritionSummary.LabValueView("FERRITIN", "ferrytyna", 20.0, "ng/ml", "2025-06-01", null);
        var recent = new NutritionSummary.LabValueView("FERRITIN", "ferrytyna", 20.0, "ng/ml", "2026-11-01", null);

        assertThat(SupplementValidator.validate(nutrition(item), summary(List.of(), List.of(old)), TODAY))
                .extracting(SupplementValidator.Warning::blockDose)
                .containsExactly(true);
        assertThat(SupplementValidator.validate(nutrition(item), summary(List.of(), List.of(recent)), TODAY))
                .isEmpty();
    }

    @Test
    void potassiumIsNeverAdvisedButCanBeStopped() {
        assertThat(SupplementValidator.validate(nutrition(advice("potas", "potas", "zacznij teraz", 500, "mg")),
                                                summary(List.of(), List.of()), TODAY))
                .extracting(SupplementValidator.Warning::blockDose)
                .containsExactly(true);
        assertThat(SupplementValidator.validate(nutrition(advice("potas", "potas", "odstaw", 0, "")),
                                                summary(List.of(), List.of()), TODAY))
                .isEmpty();
    }

    @Test
    void missingExplanationIsAWarningOnly() {
        var item = new HealthAnalysis.SupplementAdvice("omega-3", "omega-3", "zacznij teraz", "kapsułki", "", 1, "g",
                                                       "", "", "ważne", "", "", "", "", "B", "słabe", "", "");

        assertThat(SupplementValidator.validate(nutrition(item), summary(List.of(), List.of()), TODAY))
                .singleElement()
                .satisfies(w -> {
                    assertThat(w.blockDose()).isFalse();
                    assertThat(w.message()).contains("uzasadnienia");
                });
    }

    @Test
    void blockedItemIsMarkedInTheStoredAnswerAndNotReadBackAsAStart() {
        var nutrition = nutrition(advice("witamina D3", "witamina D", "zacznij teraz", 5000, "IU"),
                                  advice("Magnez", "magnez", "zacznij teraz", 200, "mg"));
        String json = "{\"nutrition\":{\"supplementation\":[{\"name\":\"witamina D3\",\"status\":\"zacznij teraz\","
                + "\"dailyAmount\":5000,\"amountUnit\":\"IU\"},{\"name\":\"Magnez\",\"status\":\"zacznij teraz\","
                + "\"dailyAmount\":200,\"amountUnit\":\"mg\"}]}}";

        String marked = SupplementValidator.markBlocked(json, nutrition, summary(List.of(), List.of()), TODAY);

        var report = new pl.diabetes.calculator.model.entity.MonthlyHealthReport();
        report.setAnalysisJson(marked);
        var past = PastRecommendation.of(report);
        assertThat(past.get(0)
                       .blockedReason()).contains("UL");
        assertThat(past.get(0)
                       .isStart()).isFalse();
        assertThat(past.get(1)
                       .blocked()).isFalse();
        assertThat(past.get(1)
                       .isStart()).isTrue();
        assertThat(SupplementValidator.markBlocked(json, nutrition(), summary(List.of(), List.of()), TODAY))
                .isEqualTo(json);
    }
}
