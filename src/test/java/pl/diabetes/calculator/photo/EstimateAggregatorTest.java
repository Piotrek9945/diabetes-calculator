package pl.diabetes.calculator.photo;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class EstimateAggregatorTest {

    private final EstimateAggregator aggregator = new EstimateAggregator(new AiProperties());

    static ModelEstimate estimate(String label, int carbs, int energy) {
        return estimate(label, carbs, energy, ModelEstimate.Confidence.HIGH, "");
    }

    static ModelEstimate estimate(String label, int carbs, int energy, ModelEstimate.Confidence confidence, String remarks) {
        return new ModelEstimate(label, List.of(new ModelEstimate.Item("chleb", 100, carbs, 5, 4, energy)), confidence, remarks);
    }

    static EstimateAggregator.Outcome ok(String label, int carbs, int energy) {
        return EstimateAggregator.Outcome.success(estimate(label, carbs, energy));
    }

    @ParameterizedTest(name = "carbs {0} vs {1} -> {2}")
    @CsvSource({
            // spread = largest |value / mean - 1|; tolerance 5 g always green
            "100, 135, GREEN",   // 14.9%
            "100, 136, YELLOW",  // 15.3%
            "100, 185, YELLOW",  // 29.8%
            "100, 186, RED",     // 30.1%
            "10, 15, GREEN",     // 20% but only 5 g apart
            "10, 16, YELLOW",    // 23%, 6 g apart
            "10, 20, RED",       // 33%
            "0, 0, GREEN"})
    void flagFromCarbsSpread(int carbsA, int carbsB, AgreementFlag expected) {
        PhotoEstimateResponse response = aggregator.aggregate(List.of(ok("A", carbsA, 500), ok("B", carbsB, 500)));

        assertThat(response.flag()).isEqualTo(expected);
        assertThat(response.requiresExtraConfirmation()).isEqualTo(expected == AgreementFlag.RED);
        assertThat(response.confirmable()).isTrue();
    }

    @Test
    void collectsDistinctQuestionsWhenTheFlagIsNotGreen() {
        // D (170 g) is left out; A, B, C (100-150 g, mean 120) still differ by 25%: yellow
        PhotoEstimateResponse response = aggregator.aggregate(List.of(
                EstimateAggregator.Outcome.success(estimate("A", 100, 700).withQuestion("Czy sos jest słodki?")),
                EstimateAggregator.Outcome.success(estimate("B", 110, 700).withQuestion("czy sos jest słodki? ")),
                EstimateAggregator.Outcome.success(estimate("C", 150, 700).withQuestion("Czy herbata jest słodzona?")),
                EstimateAggregator.Outcome.success(estimate("D", 170, 700))));

        assertThat(response.flag()).isEqualTo(AgreementFlag.YELLOW);
        assertThat(response.questions()).containsExactly("Czy sos jest słodki?", "Czy herbata jest słodzona?");
    }

    @Test
    void noQuestionsWhenTheFlagIsGreen() {
        PhotoEstimateResponse response = aggregator.aggregate(List.of(
                EstimateAggregator.Outcome.success(estimate("A", 40, 300).withQuestion("Czy sos jest słodki?")),
                EstimateAggregator.Outcome.success(estimate("B", 41, 300).withQuestion("Czy herbata jest słodzona?"))));

        assertThat(response.flag()).isEqualTo(AgreementFlag.GREEN);
        assertThat(response.questions()).isEmpty();
    }

    @Test
    void energySpreadAlsoDecidesTheFlag() {
        PhotoEstimateResponse response = aggregator.aggregate(List.of(ok("A", 50, 400), ok("B", 50, 900)));

        assertThat(response.flag()).isEqualTo(AgreementFlag.RED);
        assertThat(response.extraConfirmationReason()).contains("Modele różnią się o więcej niż 30%");
    }

    @Test
    void finalValuesAreRoundedMeans() {
        PhotoEstimateResponse response = aggregator.aggregate(List.of(ok("A", 27, 180), ok("B", 28, 191)));

        assertThat(response.carbs()).isEqualTo(28); // 27.5
        assertThat(response.energy()).isEqualTo(186); // 185.5
        assertThat(response.fat()).isEqualTo(5);
        assertThat(response.protein()).isEqualTo(4);
        assertThat(response.mealName()).isEqualTo("chleb");
    }

    @Test
    void fullMessageForAgreeingModels() {
        ModelEstimate claude = new ModelEstimate("Claude", List.of(
                new ModelEstimate.Item("chleb biały", 80, 25, 6, 3, 160),
                new ModelEstimate.Item("sałatka jarzynowa", 50, 3, 1, 1, 25)), ModelEstimate.Confidence.HIGH, "");
        ModelEstimate gemini = new ModelEstimate("Gemini", List.of(new ModelEstimate.Item("kanapka", 130, 30, 8, 5, 200)),
                                                 ModelEstimate.Confidence.MEDIUM, "sos może zawierać cukier");

        PhotoEstimateResponse response = aggregator.aggregate(List.of(EstimateAggregator.Outcome.success(claude),
                                                                      EstimateAggregator.Outcome.success(gemini)));

        assertThat(response.message()).isEqualTo("""
                🟢 Zgodność modeli:\r
                - 🌾 3% (2 g)\r
                - 🔥 4% (15 kcal)\r
                \r
                🗒 Lista składników (wg Claude):\r
                • chleb biały (🌾 25 g, 🧈 6 g, 🥚 3 g, 🔥 160 kcal)\r
                • sałatka jarzynowa (🌾 3 g, 🧈 1 g, 🥚 1 g, 🔥 25 kcal)\r
                ——————————\r
                🟰 Suma (średnia modeli):\r
                🌾 29 g\r
                🧈 8 g\r
                🥚 5 g\r
                🔥 193 kcal\r
                \r
                \r
                \r
                ——————————\r
                🤖 Modele:\r
                • Claude: 🌾 28 g, 🔥 185 kcal\r
                • Gemini: 🌾 30 g, 🔥 200 kcal\r
                ⚠️ Gemini: sos może zawierać cukier""");
        assertThat(response.flag()).isEqualTo(AgreementFlag.GREEN); // "medium" is the usual answer, not unsure
        assertThat(response.mealName()).isEqualTo("chleb biały, sałatka jarzynowa");
        assertThat(response.requiresExtraConfirmation()).isFalse();
        assertThat(response.extraConfirmationReason()).isNull();
    }

    @Test
    void redFlagMessage() {
        PhotoEstimateResponse response = aggregator.aggregate(List.of(ok("A", 40, 300), ok("B", 90, 320)));

        assertThat(response.message()).startsWith("""
                🔴 Różnica między modelami za duża:\r
                - 🌾 38% (50 g)\r
                - 🔥 3% (20 kcal)\r
                ⚠️ Wymaganie jakości niespełnione – sprawdź wartości przed dodaniem\r
                """);
        assertThat(response.message()).contains("""
                🤖 Modele (różnica od średniej):\r
                • A: 🌾 40 g (-38%), 🔥 300 kcal (-3%)\r
                • B: 🌾 90 g (+38%), 🔥 320 kcal (+3%)\r
                """);
        assertThat(response.confirmable()).isTrue();
        assertThat(response.requiresExtraConfirmation()).isTrue();
    }

    @Test
    void redFlagMarksTheModelFurthestFromTheAverage() {
        // four models all far apart: D is left out, the other three still differ, so the flag is red and the
        // furthest of those three is marked
        PhotoEstimateResponse response = aggregator.aggregate(List.of(ok("A", 30, 200), ok("B", 40, 260),
                                                                      ok("C", 55, 340), ok("D", 70, 430)));

        assertThat(response.flag()).isEqualTo(AgreementFlag.RED);
        assertThat(response.message()).contains("""
                • A: 🌾 30 g (-28%), 🔥 200 kcal (-25%)\r
                • B: 🌾 40 g (-4%), 🔥 260 kcal (-3%)\r
                • C: 🌾 55 g (+32%), 🔥 340 kcal (+27%) – najdalej od średniej\r
                • D: 🌾 70 g (+68%), 🔥 430 kcal (+61%) – pominięty (odstający)\r
                """);
    }

    @Test
    void anOutlierOutvotedByTheOthersIsLeftOut() {
        // Haiku, G3.7 Flash, G3.6 Flash from the lentil photo of 2026-12-03: the two Flash models agree
        PhotoEstimateResponse response = aggregator.aggregate(List.of(ok("Haiku", 43, 245), ok("G3.7 Flash", 30, 195),
                                                                      ok("G3.6 Flash", 30, 193)));

        assertThat(response.flag()).isEqualTo(AgreementFlag.GREEN);
        assertThat(response.carbs()).isEqualTo(30);
        assertThat(response.energy()).isEqualTo(194);
        assertThat(response.message()).contains("Powód: pominięto odstający model: Haiku")
                                      .contains("• Haiku: 🌾 43 g, 🔥 245 kcal – pominięty (odstający)");
        assertThat(response.requiresExtraConfirmation()).isFalse();
    }

    @Test
    void escalationIsNeededWhenFirstStageDisagreesOrIsIncomplete() {
        assertThat(aggregator.needsEscalation(List.of(ok("A", 40, 300), ok("B", 44, 310)))).isFalse(); // 4 g apart
        assertThat(aggregator.needsEscalation(List.of(ok("A", 100, 700), ok("B", 130, 700)))).isFalse(); // 13%
        assertThat(aggregator.needsEscalation(List.of(ok("A", 100, 700), ok("B", 140, 700)))).isTrue(); // 17%, 40 g
        assertThat(aggregator.needsEscalation(List.of(ok("A", 40, 300), ok("B", 40, 900)))).isTrue(); // kcal count too
        assertThat(aggregator.needsEscalation(List.of(ok("A", 40, 300),
                                                      EstimateAggregator.Outcome.failure("B", "timeout")))).isTrue();
    }

    @Test
    void escalationReasons() {
        EstimateAggregator.Outcome lowA = EstimateAggregator.Outcome.success(
                estimate("A", 40, 300, ModelEstimate.Confidence.LOW, ""));
        EstimateAggregator.Outcome lowB = EstimateAggregator.Outcome.success(
                estimate("B", 41, 300, ModelEstimate.Confidence.LOW, ""));

        assertThat(aggregator.escalationReason(List.of(ok("A", 40, 300), ok("B", 42, 310)))).isEmpty();
        assertThat(aggregator.escalationReason(List.of(lowA, ok("B", 42, 310))))
                .contains("Niska pewność: A");
        assertThat(aggregator.escalationReason(List.of(lowA, lowB))).contains("Niska pewność: A, B");
        assertThat(aggregator.escalationReason(List.of(lowA, ok("B", 60, 310)))) // disagreement wins
                .contains("Modele podstawowe różniły się");
        assertThat(aggregator.escalationReason(List.of(lowA, EstimateAggregator.Outcome.failure("B", "timeout"))))
                .contains("Nie wszystkie modele podstawowe odpowiedziały");
    }

    @Test
    void escalatedModelsAreNamedInTheMessage() {
        PhotoEstimateResponse response = aggregator.aggregate(List.of(ok("A", 40, 300), ok("B", 42, 310)),
                                                              "Niska pewność: A", List.of("Sonnet", "G3.7 Flash"));

        assertThat(response.message()).contains("🔁 Niska pewność: A – dopytano: Sonnet, G3.7 Flash\r\n");
        assertThat(aggregator.aggregate(List.of(ok("A", 40, 300), ok("B", 42, 310))).message()).doesNotContain("🔁");
    }

    @Test
    void costOfTheAnsweredCallsIsShownInZloty() {
        PhotoEstimateResponse response = aggregator.aggregate(List.of(
                EstimateAggregator.Outcome.success(estimate("A", 40, 300).withCostUsd(0.0028)),
                EstimateAggregator.Outcome.success(estimate("B", 42, 310).withCostUsd(0.0011)),
                EstimateAggregator.Outcome.failure("C", "timeout")));

        // ($0.0028 + $0.0011) * 4.1002 = 0.01599 zł
        assertThat(response.message()).endsWith("💰 Koszt zapytania: ~0,016 zł (2 modele)");
    }

    @Test
    void billedFailedCallsCountTowardsTheTotalCost() {
        PhotoEstimateResponse response = aggregator.aggregate(List.of(
                EstimateAggregator.Outcome.success(estimate("A", 40, 300).withCostUsd(0.0028)),
                EstimateAggregator.Outcome.success(estimate("B", 42, 310).withCostUsd(0.0011)),
                EstimateAggregator.Outcome.failure("C", "odpowiedź została ucięta", 0.01)));

        // ($0.0028 + $0.0011 + $0.01) * 4.1002 = 0.0570 zł
        assertThat(response.costUsd()).isCloseTo(0.0139, within(1e-9));
        assertThat(response.costPln()).isCloseTo(0.0139 * AiProperties.USD_TO_PLN, within(1e-9));
        assertThat(response.message()).endsWith("💰 Koszt zapytania: ~0,057 zł (3 modele)");
    }

    @Test
    void costIsNullWithoutAnyPrice() {
        PhotoEstimateResponse response = aggregator.aggregate(List.of(ok("A", 40, 300), ok("B", 42, 310)));

        assertThat(response.costUsd()).isNull();
        assertThat(response.costPln()).isNull();
    }

    @Test
    void rejectedEstimateStillReportsTheCostOfBilledCalls() {
        PhotoEstimateResponse response = aggregator.aggregate(List.of(
                EstimateAggregator.Outcome.failure("Claude", "odpowiedź została ucięta", 0.5),
                EstimateAggregator.Outcome.failure("Gemini", "brak odpowiedzi (przekroczono czas)")));

        assertThat(response.confirmable()).isFalse();
        assertThat(response.costUsd()).isEqualTo(0.5);
        assertThat(response.message()).endsWith("💰 Koszt zapytania: ~2,05 zł (1 model)");
    }

    @Test
    void sameQuestionWordedDifferentlyIsAskedOnce() {
        PhotoEstimateResponse response = aggregator.aggregate(List.of(
                EstimateAggregator.Outcome.success(estimate("A", 100, 700).withQuestion("Czy sos jest słodki?")),
                EstimateAggregator.Outcome.success(estimate("B", 110, 700).withQuestion("Czy ten sos jest słodzony?")),
                EstimateAggregator.Outcome.success(estimate("C", 150, 700).withQuestion("Jaki to sos – słodki?")),
                EstimateAggregator.Outcome.success(estimate("D", 170, 700).withQuestion("Ile ryżu jest pod sosem?"))));

        // not green (D is left out, A-C still differ by 25%), so the questions are returned
        assertThat(response.questions()).containsExactly("Czy sos jest słodki?", "Ile ryżu jest pod sosem?");
    }

    @Test
    void costLineUsesPolishPluralAndIsLeftOutWithoutPrices() {
        assertThat(EstimateAggregator.costLine(List.of(estimate("A", 1, 1).withCostUsd(0.5))))
                .isEqualTo("💰 Koszt zapytania: ~2,05 zł (1 model)\r\n");
        assertThat(EstimateAggregator.costLine(List.of(estimate("A", 1, 1).withCostUsd(0.1),
                                                       estimate("B", 1, 1).withCostUsd(0.1),
                                                       estimate("C", 1, 1).withCostUsd(0.1),
                                                       estimate("D", 1, 1).withCostUsd(0.1),
                                                       estimate("E", 1, 1).withCostUsd(0.1))))
                .isEqualTo("💰 Koszt zapytania: ~2,05 zł (5 modeli)\r\n");
        assertThat(EstimateAggregator.costLine(List.of(estimate("A", 1, 1)))).isEmpty();
    }

    @Test
    void agreeingModelsShowNoDeviation() {
        PhotoEstimateResponse response = aggregator.aggregate(List.of(ok("A", 40, 300), ok("B", 42, 310)));

        assertThat(response.message()).contains("🤖 Modele:\r\n• A: 🌾 40 g, 🔥 300 kcal\r\n");
    }

    @Test
    void twoSilentModelsAfterBothStagesMakeTheFlagRed() {
        List<EstimateAggregator.Outcome> outcomes = List.of(
                ok("A", 40, 300), ok("B", 41, 305),
                EstimateAggregator.Outcome.failure("C", "brak odpowiedzi (przekroczono czas)"),
                EstimateAggregator.Outcome.failure("D", "błąd API"));

        PhotoEstimateResponse response = aggregator.aggregate(outcomes, "Niska pewność: A", List.of("C", "D"));

        assertThat(response.flag()).isEqualTo(AgreementFlag.RED);
        assertThat(response.requiresExtraConfirmation()).isTrue();
        assertThat(response.message()).startsWith("🔴 Zgodność modeli:").contains("Powód: (2/4) modele bez odpowiedzi");
        // one silent model of four, or two silent models without stage 2, keep the flag from the agreement
        assertThat(aggregator.aggregate(List.of(ok("A", 40, 300), ok("B", 41, 305), ok("C", 40, 300),
                                                EstimateAggregator.Outcome.failure("D", "błąd API")),
                                        "x", List.of("C", "D")).flag()).isEqualTo(AgreementFlag.GREEN);
        assertThat(aggregator.aggregate(List.of(ok("A", 40, 300),
                                                EstimateAggregator.Outcome.failure("B", "błąd API"),
                                                EstimateAggregator.Outcome.failure("C", "błąd API"))).flag())
                .isEqualTo(AgreementFlag.YELLOW);
    }

    @Test
    void mediumConfidenceIsNotUnsureButLowIs() {
        PhotoEstimateResponse medium = aggregator.aggregate(List.of(
                EstimateAggregator.Outcome.success(estimate("A", 40, 300, ModelEstimate.Confidence.MEDIUM, "")),
                EstimateAggregator.Outcome.success(estimate("B", 41, 305, ModelEstimate.Confidence.MEDIUM, ""))));
        PhotoEstimateResponse low = aggregator.aggregate(List.of(
                EstimateAggregator.Outcome.success(estimate("A", 40, 300, ModelEstimate.Confidence.HIGH, "")),
                EstimateAggregator.Outcome.success(estimate("B", 41, 305, ModelEstimate.Confidence.LOW, ""))));

        assertThat(medium.flag()).isEqualTo(AgreementFlag.GREEN);
        assertThat(low.flag()).isEqualTo(AgreementFlag.RED);
        assertThat(low.message()).contains("Powód: niska pewność modeli (B 🔴)");
        // medium does not start stage 2 either; low does
        assertThat(aggregator.needsEscalation(List.of(
                EstimateAggregator.Outcome.success(estimate("A", 40, 300, ModelEstimate.Confidence.MEDIUM, "")),
                EstimateAggregator.Outcome.success(estimate("B", 41, 305, ModelEstimate.Confidence.MEDIUM, ""))))).isFalse();
        assertThat(aggregator.needsEscalation(List.of(
                EstimateAggregator.Outcome.success(estimate("A", 40, 300, ModelEstimate.Confidence.HIGH, "")),
                EstimateAggregator.Outcome.success(estimate("B", 41, 305, ModelEstimate.Confidence.LOW, ""))))).isTrue();
    }

    @Test
    void notGreenFlagShowsTheDeltaAsTheReason() {
        // carbs 20% from the mean (yellow), kcal the same
        PhotoEstimateResponse yellow = aggregator.aggregate(List.of(ok("A", 100, 700), ok("B", 150, 700)));
        PhotoEstimateResponse red = aggregator.aggregate(List.of(ok("A", 40, 300), ok("B", 90, 320)));

        assertThat(yellow.flag()).isEqualTo(AgreementFlag.YELLOW);
        assertThat(yellow.message()).contains("\r\nPowód: Δ 20%\r\n");
        assertThat(red.message()).contains("\r\nPowód: Δ 38%\r\n");
        assertThat(aggregator.aggregate(List.of(ok("A", 40, 300), ok("B", 41, 305))).message()).doesNotContain("Powód");
    }

    @Test
    void allFirstStageModelsSilentRejectsWithTheReason() {
        List<EstimateAggregator.Outcome> silent = List.of(EstimateAggregator.Outcome.failure("A", "błąd API"),
                                                          EstimateAggregator.Outcome.failure("B", "błąd API"));

        PhotoEstimateResponse response = aggregator.aggregate(silent, null, List.of(), true);

        assertThat(EstimateAggregator.allSilent(silent)).isTrue();
        assertThat(response.confirmable()).isFalse();
        assertThat(response.message()).contains("Powód: (2/2) modele bez odpowiedzi. Nie przechodzę do drugiego etapu analizy.");
    }

    @Test
    void singleModelNeedsExtraConfirmationAndShowsTheOtherModelsError() {
        PhotoEstimateResponse response = aggregator.aggregate(List.of(
                ok("Claude", 40, 300), EstimateAggregator.Outcome.failure("Gemini", "brak odpowiedzi (przekroczono czas)")));

        assertThat(response.flag()).isEqualTo(AgreementFlag.YELLOW);
        assertThat(response.carbs()).isEqualTo(40);
        assertThat(response.requiresExtraConfirmation()).isTrue();
        assertThat(response.message()).startsWith("🟡 Brak porównania – odpowiedział tylko jeden model")
                                      .endsWith("❌ Gemini: brak odpowiedzi (przekroczono czas)");
    }

    @Test
    void noModelAnsweredIsNotConfirmable() {
        PhotoEstimateResponse response = aggregator.aggregate(List.of(
                EstimateAggregator.Outcome.failure("Claude", "błąd API (HTTP 500)"),
                EstimateAggregator.Outcome.failure("Gemini", "limit zapytań API przekroczony")));

        assertThat(response.confirmable()).isFalse();
        assertThat(response.flag()).isNull();
        assertThat(response.carbs()).isNull();
        assertThat(response.message()).isEqualTo("""
                ❌ Nie udało się oszacować posiłku:\r
                ❌ Claude: błąd API (HTTP 500)\r
                ❌ Gemini: limit zapytań API przekroczony""");
    }

    @Test
    void safetyLimitsRequireExtraConfirmation() {
        PhotoEstimateResponse response = aggregator.aggregate(List.of(ok("A", 160, 2100), ok("B", 160, 2100)));

        assertThat(response.flag()).isEqualTo(AgreementFlag.GREEN);
        assertThat(response.requiresExtraConfirmation()).isTrue();
        assertThat(response.extraConfirmationReason()).isEqualTo("""
                Bardzo dużo węglowodanów: 160 g (limit 150 g).
                Bardzo dużo energii: 2100 kcal (limit 2000 kcal).""");
        assertThat(response.message()).contains("⚠️ Bardzo dużo węglowodanów: 160 g (limit 150 g).");
    }

    @Test
    void lowConfidenceRequiresExtraConfirmation() {
        PhotoEstimateResponse response = aggregator.aggregate(List.of(
                ok("Claude", 40, 300),
                EstimateAggregator.Outcome.success(estimate("Gemini", 40, 300, ModelEstimate.Confidence.LOW, ""))));

        assertThat(response.requiresExtraConfirmation()).isTrue();
        assertThat(response.message()).contains("• Gemini: 🌾 40 g, 🔥 300 kcal (niska pewność)");
        assertThat(response.extraConfirmationReason()).isEqualTo("Gemini ocenia swoją pewność jako niską.");
    }

    @Test
    void foodListComesFromTheModelClosestToTheMean() {
        PhotoEstimateResponse response = aggregator.aggregate(List.of(
                EstimateAggregator.Outcome.success(new ModelEstimate("A", List.of(new ModelEstimate.Item("pizza", 300, 90, 30, 30, 750)), ModelEstimate.Confidence.HIGH, "")),
                EstimateAggregator.Outcome.success(new ModelEstimate("B", List.of(new ModelEstimate.Item("pizza margherita", 280, 80, 28, 28, 700)), ModelEstimate.Confidence.HIGH, "")),
                EstimateAggregator.Outcome.success(new ModelEstimate("C", List.of(new ModelEstimate.Item("placek", 250, 70, 25, 25, 650)), ModelEstimate.Confidence.HIGH, ""))));

        assertThat(response.mealName()).isEqualTo("pizza margherita");
        assertThat(response.message()).contains("Lista składników (wg B)");
    }
}
