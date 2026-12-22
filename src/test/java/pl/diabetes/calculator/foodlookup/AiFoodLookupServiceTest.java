package pl.diabetes.calculator.foodlookup;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.photo.AgreementFlag;
import pl.diabetes.calculator.photo.AiProperties;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiFoodLookupServiceTest {

    private static FoodLookupModel model(String label, FoodLookupAnswer answer) {
        return new FoodLookupModel() {
            @Override
            public String label() {
                return label;
            }

            @Override
            public FoodLookupAnswer lookup(FoodLookupRequest request) {
                return answer;
            }
        };
    }

    private static FoodLookupModel failing(String label) {
        return new FoodLookupModel() {
            @Override
            public String label() {
                return label;
            }

            @Override
            public FoodLookupAnswer lookup(FoodLookupRequest request) {
                throw new FoodLookupException("błąd API (HTTP 500)");
            }
        };
    }

    private static FoodLookupModel slow(String label) {
        return new FoodLookupModel() {
            @Override
            public String label() {
                return label;
            }

            @Override
            public FoodLookupAnswer lookup(FoodLookupRequest request) {
                try {
                    Thread.sleep(10_000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return new FoodLookupAnswer(label, true, "x", 1, 1, 1, 1, 1);
            }
        };
    }

    @Test
    void averagesTheModelsAndTakesTheNameOfTheFirst() {
        AiFoodLookupService service = new AiFoodLookupService(List.of(
                model("A", new FoodLookupAnswer("A", true, "chleb orkiszowy", 14, 3, 1, 80, 40)),
                model("B", new FoodLookupAnswer("B", true, "pieczywo orkiszowe", 16, 4, 2, 90, 50))), 5);

        FoodLookupAnswer answer = service.lookup("chleba orkiszowy", 1, "kromka").orElseThrow();

        assertThat(answer.name()).isEqualTo("chleb orkiszowy");
        assertThat(answer.modelLabel()).isEqualTo("A + B");
        assertThat(answer.carbs()).isEqualTo(15);
        assertThat(answer.protein()).isEqualTo(3.5);
        assertThat(answer.fat()).isEqualTo(1.5);
        assertThat(answer.energy()).isEqualTo(85);
        assertThat(answer.portionGrams()).isEqualTo(45);
    }

    @Test
    void usesTheOtherModelWhenOneFailsOrDoesNotKnowTheFood() {
        FoodLookupAnswer b = new FoodLookupAnswer("B", true, "hummus", 3, 2, 5, 65, 30);

        assertThat(new AiFoodLookupService(List.of(failing("A"), model("B", b)), 5).lookup("hummus", 1, "sztuka"))
                .map(FoodLookupAnswer::carbs).contains(3.0);
        assertThat(new AiFoodLookupService(List.of(model("A", new FoodLookupAnswer("A", false, null, 0, 0, 0, 0, 0)),
                                                   model("B", b)), 5).lookup("hummus", 1, "sztuka"))
                .map(FoodLookupAnswer::name).contains("hummus");
    }

    @Test
    void emptyWhenNoModelKnowsTheFoodOrAnswersInTime() {
        // "I do not know this food" is as silent as a failure
        assertThat(new AiFoodLookupService(List.of(failing("A"),
                                                   model("B", new FoodLookupAnswer("B", false, null, 0, 0, 0, 0, 0))),
                                           5).lookup("abrakadabra", 1, "sztuka"))
                .map(FoodLookupAnswer::reason).hasValueSatisfying(r -> assertThat(r).startsWith("(2/2) modele bez odpowiedzi"));
        assertThat(new AiFoodLookupService(List.of(slow("A")), 0).lookup("hummus", 1, "sztuka"))
                .map(FoodLookupAnswer::known).contains(false);
        assertThat(new AiFoodLookupService(List.of(), 5).lookup("hummus", 1, "sztuka")).isEqualTo(Optional.empty());
    }

    private static FoodLookupAnswer flagged(String label, AgreementFlag flag, double carbs) {
        return new FoodLookupAnswer(label, true, "sos winegret", carbs, 0, 7, 67, 15, flag);
    }

    /** A model that counts how many times it was asked. */
    private static FoodLookupModel counting(String label, FoodLookupAnswer answer, AtomicInteger calls) {
        return new FoodLookupModel() {
            @Override
            public String label() {
                return label;
            }

            @Override
            public FoodLookupAnswer lookup(FoodLookupRequest request) {
                calls.incrementAndGet();
                return answer;
            }
        };
    }

    @Test
    void doesNotAskStageTwoWhenStageOneIsGreen() {
        AtomicInteger stageTwoCalls = new AtomicInteger();
        AiFoodLookupService service = new AiFoodLookupService(
                List.of(model("A", flagged("A", AgreementFlag.GREEN, 1)), model("B", flagged("B", AgreementFlag.GREEN, 3))),
                List.of(counting("C", flagged("C", AgreementFlag.GREEN, 9), stageTwoCalls)), 5);

        FoodLookupAnswer answer = service.lookup("sos winegret", 1, "łyżka").orElseThrow();

        assertThat(stageTwoCalls).hasValue(0);
        assertThat(answer.modelLabel()).isEqualTo("A + B");
        assertThat(answer.flag()).isEqualTo(AgreementFlag.GREEN);
    }

    @Test
    void asksStageTwoWhenAStageOneModelIsNotGreen() {
        AtomicInteger stageTwoCalls = new AtomicInteger();
        AiFoodLookupService service = new AiFoodLookupService(
                List.of(model("A", flagged("A", AgreementFlag.GREEN, 1)), model("B", flagged("B", AgreementFlag.YELLOW, 3))),
                List.of(counting("C", flagged("C", AgreementFlag.GREEN, 3), stageTwoCalls),
                        model("D", flagged("D", AgreementFlag.GREEN, 4))), 5);

        FoodLookupAnswer answer = service.lookup("sos winegret", 1, "łyżka").orElseThrow();

        assertThat(stageTwoCalls).hasValue(1);
        assertThat(answer.modelLabel()).isEqualTo("A + B + C + D");
        assertThat(answer.carbs()).isEqualTo(2.75);
        // stage 2 confirmed it: one unsure model of four is not enough for a yellow flag
        assertThat(answer.flag()).isEqualTo(AgreementFlag.GREEN);
    }

    @Test
    void asksStageTwoWhenOneStageOneModelReturnedNothing() {
        FoodLookupAnswer c = flagged("C", AgreementFlag.GREEN, 3);
        FoodLookupAnswer unknown = new FoodLookupAnswer("B", false, null, 0, 0, 0, 0, 0);

        for (FoodLookupModel notAnswering : List.of(failing("B"), model("B", unknown))) {
            AiFoodLookupService service = new AiFoodLookupService(
                    List.of(model("A", flagged("A", AgreementFlag.GREEN, 1)), notAnswering),
                    List.of(model("C", c)), 5);

            assertThat(service.lookup("sos winegret", 1, "łyżka").orElseThrow().modelLabel()).isEqualTo("A + C");
        }
    }

    @Test
    void flagIsRedWhenTwoOfTheFourModelsReturnNoValues() {
        FoodLookupAnswer green = flagged("A", AgreementFlag.GREEN, 1);

        FoodLookupAnswer twoSilent = new AiFoodLookupService(
                List.of(model("A", green), failing("B")),
                List.of(failing("C"), model("D", flagged("D", AgreementFlag.GREEN, 3))), 5)
                .lookup("sos winegret", 1, "łyżka").orElseThrow();
        FoodLookupAnswer oneSilent = new AiFoodLookupService(
                List.of(model("A", green), failing("B")),
                List.of(model("C", flagged("C", AgreementFlag.GREEN, 2)),
                        model("D", flagged("D", AgreementFlag.GREEN, 3))), 5)
                .lookup("sos winegret", 1, "łyżka").orElseThrow();

        assertThat(twoSilent.flag()).isEqualTo(AgreementFlag.RED);
        assertThat(oneSilent.flag()).isEqualTo(AgreementFlag.GREEN);
    }

    @Test
    void allStageOneModelsSilentGiveTheReasonAndSkipStageTwo() {
        AtomicInteger stageTwoCalls = new AtomicInteger();
        AiFoodLookupService service = new AiFoodLookupService(
                List.of(failing("A"), failing("B")),
                List.of(counting("C", flagged("C", AgreementFlag.GREEN, 3), stageTwoCalls)), 5);

        FoodLookupAnswer answer = service.lookup("sos winegret", 1, "łyżka").orElseThrow();

        assertThat(answer.known()).isFalse();
        assertThat(answer.reason()).startsWith("(2/2) modele bez odpowiedzi. Nie przechodzę do drugiego etapu analizy.")
                                   .contains("\r\nSzczegóły: A: ", "B: ");
        assertThat(stageTwoCalls).hasValue(0);
    }

    @Test
    void reasonsOfANotGreenFlag() {
        // one unsure model of three does not spoil the result, two of four do
        FoodLookupAnswer oneOfThree = new AiFoodLookupService(
                List.of(model("A", flagged("A", AgreementFlag.GREEN, 1)), model("B", flagged("B", AgreementFlag.YELLOW, 3))),
                List.of(model("C", flagged("C", AgreementFlag.GREEN, 2))), 5).lookup("x", 1, "sztuka").orElseThrow();
        FoodLookupAnswer twoOfFour = new AiFoodLookupService(
                List.of(model("A", flagged("A", AgreementFlag.GREEN, 1)), model("B", flagged("B", AgreementFlag.YELLOW, 3))),
                List.of(model("C", flagged("C", AgreementFlag.GREEN, 2)), model("D", flagged("D", AgreementFlag.RED, 2))), 5)
                .lookup("x", 1, "sztuka").orElseThrow();
        FoodLookupAnswer silent = new AiFoodLookupService(
                List.of(model("A", flagged("A", AgreementFlag.GREEN, 1)), failing("B")),
                List.of(failing("C"), model("D", flagged("D", AgreementFlag.GREEN, 3))), 5)
                .lookup("x", 1, "sztuka").orElseThrow();
        FoodLookupAnswer delta = new AiFoodLookupService(
                List.of(model("A", flagged("A", AgreementFlag.GREEN, 2)), model("B", flagged("B", AgreementFlag.GREEN, 52))),
                List.of(), 5).lookup("x", 1, "sztuka").orElseThrow();

        assertThat(oneOfThree.flag()).isEqualTo(AgreementFlag.GREEN);
        assertThat(oneOfThree.reason()).isNull();
        assertThat(twoOfFour.flag()).isEqualTo(AgreementFlag.RED);
        assertThat(twoOfFour.reason()).isEqualTo("niska pewność modeli (B 🟡, D 🔴)");
        assertThat(silent.reason()).isEqualTo("(2/4) modele bez odpowiedzi");
        assertThat(delta.flag()).isEqualTo(AgreementFlag.RED);
        assertThat(delta.reason()).startsWith("Δ 93%"); // 52 g vs the mean of 27 g
    }

    @Test
    void anOutlierIsLeftOutOfTheMeanAndTheFlag() {
        // the apple bite: three models agree, G3.5 Lite answered for a whole apple
        FoodLookupAnswer answer = new AiFoodLookupService(
                List.of(model("G3.6 Flash", flagged("G3.6 Flash", AgreementFlag.GREEN, 1.6)),
                        model("G3.5 Lite", flagged("G3.5 Lite", AgreementFlag.GREEN, 14.2))),
                List.of(model("Sonnet", flagged("Sonnet", AgreementFlag.GREEN, 2.5)),
                        model("G3.7 Flash", flagged("G3.7 Flash", AgreementFlag.GREEN, 2.3))), 5)
                .lookup("kęs jabłka", 1, "sztuka").orElseThrow();

        assertThat(answer.modelLabel()).isEqualTo("G3.6 Flash + Sonnet + G3.7 Flash");
        assertThat(answer.carbs()).isCloseTo(2.13, org.assertj.core.api.Assertions.within(0.01));
        assertThat(answer.flag()).isEqualTo(AgreementFlag.GREEN);
        assertThat(answer.reason()).isEqualTo("pominięto odstający model: G3.5 Lite");
    }

    @Test
    void doesNotAskStageTwoWhenNoStageOneModelReturnedValues() {
        AtomicInteger stageTwoCalls = new AtomicInteger();
        AiFoodLookupService service = new AiFoodLookupService(
                List.of(failing("A"), model("B", new FoodLookupAnswer("B", false, null, 0, 0, 0, 0, 0))),
                List.of(counting("C", flagged("C", AgreementFlag.GREEN, 3), stageTwoCalls)), 5);

        assertThat(service.lookup("abrakadabra", 1, "sztuka")).map(FoodLookupAnswer::reason)
                .hasValueSatisfying(r -> assertThat(r).startsWith("(2/2) modele bez odpowiedzi. Nie przechodzę do drugiego etapu analizy."));
        assertThat(stageTwoCalls).hasValue(0);
    }

    @Test
    void asksTheEscalationModelsAtOnceWhenThereAreNoStageOneModels() {
        AiFoodLookupService service = new AiFoodLookupService(
                List.of(), List.of(model("C", flagged("C", AgreementFlag.RED, 3))), 5);

        FoodLookupAnswer answer = service.lookup("sos winegret", 1, "łyżka").orElseThrow();

        assertThat(answer.modelLabel()).isEqualTo("C");
        assertThat(answer.flag()).isEqualTo(AgreementFlag.RED);
    }

    @Test
    void usesTheEnabledFirstStageModelsWithAKey() {
        AiProperties properties = new AiProperties();
        properties.setGeminiApiKey("key");
        properties.setModels(List.of(gemini("gemini-3.6-flash", true, false),
                                     gemini("gemini-3.5-flash-lite", true, false),
                                     gemini("gemini-3.7-flash", true, true),
                                     gemini("gemini-3.8-flash", false, false),
                                     claude("claude-sonnet-5-5", true, false)));

        assertThat(AiFoodLookupService.createModels(properties, false)).extracting(FoodLookupModel::label)
                                                                       .containsExactly("gemini-3.6-flash",
                                                                                        "gemini-3.5-flash-lite");
        assertThat(AiFoodLookupService.createModels(properties, true)).extracting(FoodLookupModel::label)
                                                                      .containsExactly("gemini-3.7-flash");
    }

    private static FoodLookupRequest choose(boolean countGiven) {
        return new FoodLookupRequest("dwa kubki kakao", "kubki kakao", null, countGiven,
                                     List.of("g", "sztuka", "łyżka", "szklanka"));
    }

    @Test
    void parserReadsTheChosenUnitOfTheFoodDb() {
        FoodLookupAnswer answer = FoodLookupParser.parse("A", """
                {"known":true,"name":"kakao","carbsPer100g":20,"proteinPer100g":7,"fatPer100g":5,"energyPer100g":150,"portionGrams":250,"confidence":"green",
                 "unit":"szklanki","newUnit":false,"unitPlural":"","unitForms":[]}""", choose(true));

        assertThat(answer.unit()).isEqualTo("szklanka");
        assertThat(answer.newUnit()).isFalse();
    }

    @Test
    void parserReadsANewUnitWithItsForms() {
        FoodLookupAnswer answer = FoodLookupParser.parse("A", """
                {"known":true,"name":"kakao","carbsPer100g":20,"proteinPer100g":7,"fatPer100g":5,"energyPer100g":150,"portionGrams":250,"confidence":"green",
                 "unit":"Kubek","newUnit":true,"unitPlural":"kubki","unitForms":["kubków","kubka","łyżki","dwa kubki"]}""",
                                                  choose(true));

        assertThat(answer.unit()).isEqualTo("kubek");
        assertThat(answer.newUnit()).isTrue();
        assertThat(answer.unitPlural()).isEqualTo("kubki");
        // a form of another unit and more than one word are left out
        assertThat(answer.unitForms()).containsExactly("kubków", "kubka");
    }

    @Test
    void parserRejectsGramsForACountAndAnotherUnitThanTheGivenOne() {
        assertThatThrownBy(() -> FoodLookupParser.parse("A", """
                {"known":true,"name":"kakao","carbsPer100g":20,"proteinPer100g":7,"fatPer100g":5,"energyPer100g":150,"portionGrams":100,"confidence":"green",
                 "unit":"g","newUnit":false,"unitPlural":"","unitForms":[]}""", choose(true)))
                .isInstanceOf(FoodLookupException.class);
        assertThatThrownBy(() -> FoodLookupParser.parse("A", """
                {"known":true,"name":"kakao","carbsPer100g":20,"proteinPer100g":7,"fatPer100g":5,"energyPer100g":150,"portionGrams":250,"confidence":"green",
                 "unit":"szklanka","newUnit":false,"unitPlural":"","unitForms":[]}""",
                                                         FoodLookupRequest.fixed("kakao", "łyżka")))
                .isInstanceOf(FoodLookupException.class);
    }

    @Test
    void theUnitMostModelsChoseWinsAndTheOthersAreSilent() {
        FoodLookupAnswer glass = new FoodLookupAnswer("A", true, "kakao", 20, 7, 5, 150, 250).withUnit("szklanka");
        FoodLookupAnswer glass2 = new FoodLookupAnswer("B", true, "kakao", 22, 7, 5, 160, 250).withUnit("szklanka");
        FoodLookupAnswer mug = new FoodLookupAnswer("C", true, "kakao", 30, 9, 7, 220, 330)
                .withUnit("kubek", true, "kubki", List.of("kubków"));
        AiFoodLookupService service = new AiFoodLookupService(List.of(model("A", glass), model("B", glass2),
                                                                      model("C", mug)), 5);

        FoodLookupAnswer answer = service.lookup(choose(true))
                                         .orElseThrow();

        assertThat(answer.unit()).isEqualTo("szklanka");
        assertThat(answer.modelLabel()).isEqualTo("A + B");
        assertThat(answer.carbs()).isEqualTo(21);
    }

    /** Stage 1 disagrees (25 vs 12 g) and chose the unit itself: stage 2 is asked for that unit (21.12.2026 bug). */
    @Test
    void stageTwoAfterTheModelsChoseTheUnit() {
        FoodLookupAnswer a = new FoodLookupAnswer("A", true, "kompot", 24, 0.6, 0.2, 100, 250, AgreementFlag.YELLOW)
                .withUnit("kubek", true, "kubki", List.of("kubków"));
        FoodLookupAnswer b = new FoodLookupAnswer("B", true, "kompot", 12, 0.1, 0.1, 50, 250, AgreementFlag.YELLOW)
                .withUnit("kubek", true, "kubki", List.of("kubków"));
        FoodLookupAnswer c = new FoodLookupAnswer("C", true, "kompot", 20, 0.2, 0.1, 82, 250, AgreementFlag.YELLOW)
                .withUnit("kubek", true, "kubek", List.of());
        AtomicInteger stageTwoCalls = new AtomicInteger();
        FoodLookupModel stageTwo = new FoodLookupModel() {
            @Override
            public String label() {
                return "C";
            }

            @Override
            public FoodLookupAnswer lookup(FoodLookupRequest request) {
                stageTwoCalls.incrementAndGet();
                assertThat(request.unit()).isEqualTo("kubek");
                return c;
            }
        };
        AiFoodLookupService service = new AiFoodLookupService(List.of(model("A", a), model("B", b)),
                                                              List.of(stageTwo), 5);

        FoodLookupAnswer answer = service.lookup(choose(true))
                                         .orElseThrow();

        assertThat(stageTwoCalls.get()).isEqualTo(1);
        assertThat(answer.unit()).isEqualTo("kubek");
        assertThat(answer.newUnit()).isTrue();
        assertThat(answer.unitPlural()).isEqualTo("kubki");
    }

    @Test
    void onATieAUnitOfTheFoodDbWinsOverANewOne() {
        FoodLookupAnswer mug = new FoodLookupAnswer("A", true, "kakao", 30, 9, 7, 220, 330)
                .withUnit("kubek", true, "kubki", List.of());
        FoodLookupAnswer glass = new FoodLookupAnswer("B", true, "kakao", 20, 7, 5, 150, 250).withUnit("szklanka");
        AiFoodLookupService service = new AiFoodLookupService(List.of(model("A", mug), model("B", glass)), 5);

        assertThat(service.lookup(choose(true))
                          .orElseThrow()
                          .unit()).isEqualTo("szklanka");
    }

    @Test
    void parserChecksTheAnswer() {
        assertThat(FoodLookupParser.parse("A", """
                {"known":true,"name":" chleb  orkiszowy ","carbsPer100g":31,"proteinPer100g":6,"fatPer100g":2,"energyPer100g":170,"portionGrams":50,"confidence":"green"}""", 1, "kromka"))
                .isEqualTo(new FoodLookupAnswer("A", true, "chleb orkiszowy", 15.5, 3, 1, 85, 50).withUnit("kromka"));
        assertThat(FoodLookupParser.parse("A", """
                {"known":false,"name":"","carbsPer100g":0,"proteinPer100g":0,"fatPer100g":0,"energyPer100g":0}""", 1, "sztuka").known()).isFalse();
        assertThat(FoodLookupParser.parse("A", """
                {"known":true,"name":"sos","carbsPer100g":1,"proteinPer100g":0,"fatPer100g":7,"energyPer100g":67,"portionGrams":15,"confidence":"yellow"}""",
                                          1, "łyżka").flag()).isEqualTo(AgreementFlag.YELLOW);
        assertThat(FoodLookupParser.parse("A", """
                {"known":true,"name":"sos","carbsPer100g":1,"proteinPer100g":0,"fatPer100g":7,"energyPer100g":67,"portionGrams":15,"confidence":"?"}""",
                                          1, "łyżka").flag()).isEqualTo(AgreementFlag.RED);
        assertThatThrownBy(() -> FoodLookupParser.parse("A", """
                {"known":true,"name":"cukier","carbsPer100g":-1,"proteinPer100g":0,"fatPer100g":0,"energyPer100g":0,"portionGrams":0}""", 100, "g"))
                .isInstanceOf(FoodLookupException.class);
        assertThatThrownBy(() -> FoodLookupParser.parse("A", """
                {"known":true,"name":"cukier","carbsPer100g":100,"proteinPer100g":10,"fatPer100g":0,"energyPer100g":400,"portionGrams":100}""", 100, "g"))
                .isInstanceOf(FoodLookupException.class);
        assertThat(FoodLookupParser.parse("A", """
                {"known":true,"name":"cukier","carbsPer100g":99,"proteinPer100g":0,"fatPer100g":0,"energyPer100g":400,"portionGrams":7}""", 100, "g")
                           .portionGrams()).isEqualTo(100);
        assertThatThrownBy(() -> FoodLookupParser.parse("A", """
                {"known":true,"name":"pączek","carbsPer100g":70,"proteinPer100g":20,"fatPer100g":15,"energyPer100g":600,"portionGrams":20}""", 1, "sztuka"))
                .isInstanceOf(FoodLookupException.class);
        assertThatThrownBy(() -> FoodLookupParser.parse("A", "nie wiem", 1, "sztuka"))
                .isInstanceOf(FoodLookupException.class);
    }

    private static AiProperties.Model gemini(String id, boolean enabled, boolean escalation) {
        AiProperties.Model model = new AiProperties.Model();
        model.setProvider("gemini");
        model.setModel(id);
        model.setEnabled(enabled);
        model.setEscalation(escalation);
        return model;
    }

    private static AiProperties.Model claude(String id, boolean enabled, boolean escalation) {
        AiProperties.Model model = gemini(id, enabled, escalation);
        model.setProvider("claude");
        return model;
    }
}
