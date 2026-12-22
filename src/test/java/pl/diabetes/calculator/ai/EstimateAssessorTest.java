package pl.diabetes.calculator.ai;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.photo.AgreementFlag;
import pl.diabetes.calculator.photo.AiProperties;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static pl.diabetes.calculator.photo.AgreementFlag.GREEN;
import static pl.diabetes.calculator.photo.AgreementFlag.RED;
import static pl.diabetes.calculator.photo.AgreementFlag.YELLOW;

class EstimateAssessorTest {

    private final EstimateAssessor assessor = new EstimateAssessor(new AiProperties());

    private static ModelVerdict ok(String label, double carbs, double energy) {
        return ModelVerdict.answer(label, carbs, energy, GREEN);
    }

    private static ModelVerdict sure(String label, double carbs, AgreementFlag confidence) {
        return ModelVerdict.answer(label, carbs, carbs * 5, confidence);
    }

    private static ModelVerdict silent(String label) {
        return ModelVerdict.silent(label);
    }

    @Test
    void allStageOneModelsSilentStopsWithTheReason() {
        var decision = assessor.afterStageOne(List.of(silent("A"), silent("B")), true);

        assertThat(decision.next()).isEqualTo(EstimateAssessor.Next.STOP);
        assertThat(decision.reason()).isEqualTo("(2/2) modele bez odpowiedzi. Nie przechodzę do drugiego etapu analizy.");
        assertThat(assessor.afterStageOne(List.of(silent("A"), silent("B")), false).reason())
                .isEqualTo("(2/2) modele bez odpowiedzi");
    }

    @Test
    void oneSilentStageOneModelAsksStageTwo() {
        var decision = assessor.afterStageOne(List.of(ok("A", 10, 100), silent("B")), true);

        assertThat(decision.next()).isEqualTo(EstimateAssessor.Next.ESCALATE);
    }

    @Test
    void disagreementOrUnsureModelsAskStageTwo() {
        assertThat(assessor.afterStageOne(List.of(ok("A", 40, 300), ok("B", 41, 305)), true).next())
                .isEqualTo(EstimateAssessor.Next.DONE);
        assertThat(assessor.afterStageOne(List.of(ok("A", 40, 300), ok("B", 60, 320)), true).reason())
                .isEqualTo("Modele podstawowe różniły się");
        assertThat(assessor.afterStageOne(List.of(sure("A", 40, GREEN), sure("B", 40, YELLOW)), true).reason())
                .isEqualTo("Niska pewność: B");
        assertThat(assessor.afterStageOne(List.of(ok("A", 40, 300)), true).next())
                .isEqualTo(EstimateAssessor.Next.ESCALATE);
    }

    @Test
    void deltaIsTheSpreadOfTheValueThatDecidesTheFlag() {
        // carbs 20% from the mean (yellow), kcal equal
        var yellow = assessor.assess(List.of(ok("A", 100, 700), ok("B", 150, 700)), false);
        // kcal far from the mean (red), carbs equal
        var red = assessor.assess(List.of(ok("A", 40, 300), ok("B", 40, 900)), false);

        assertThat(yellow.flag()).isEqualTo(YELLOW);
        assertThat(yellow.reasons()).containsExactly("Δ 20%");
        assertThat(red.flag()).isEqualTo(RED);
        assertThat(red.reasons()).containsExactly("Δ 50%");
        assertThat(assessor.assess(List.of(ok("A", 40, 300), ok("B", 42, 310)), false).reasonText()).isNull();
    }

    @Test
    void deltaIsTheLargestDeviationFromTheMeanOfTheKeptModels() {
        // the 13:52 photo of 2026-12-10: G3.6 Flash (45 g, 425 kcal) is left out, the mean of the other three is
        // 30 g / 293 kcal; the largest |value / mean - 1| is 38 g -> 27% (kcal 350 -> 19%)
        var assessment = assessor.assess(List.of(ok("G3.6 Flash", 45, 425), ok("G3.5 Lite", 23, 250),
                                                 ok("Sonnet", 29, 280), ok("G3.7 Flash", 38, 350)), true);

        assertThat(assessment.excluded()).isEqualTo("G3.6 Flash");
        assertThat(assessment.flag()).isEqualTo(YELLOW);
        assertThat(assessment.reasons()).containsExactly("Δ 27%", "pominięto odstający model: G3.6 Flash");
    }

    @Test
    void confidenceCountsByMajorityAndTakesTheWorstUnsureLevel() {
        List<ModelVerdict> oneOfFour = List.of(sure("A", 40, GREEN), sure("B", 40, GREEN), sure("C", 40, GREEN),
                                               sure("D", 40, RED));
        List<ModelVerdict> twoOfFour = List.of(sure("A", 40, GREEN), sure("B", 40, GREEN), sure("C", 40, YELLOW),
                                               sure("D", 40, RED));

        assertThat(assessor.assess(oneOfFour, true).flag()).isEqualTo(GREEN);
        var two = assessor.assess(twoOfFour, true);
        assertThat(two.flag()).isEqualTo(RED);
        assertThat(two.reasons()).containsExactly("niska pewność modeli (C 🟡, D 🔴)");
        // with two models it is the worse one
        assertThat(assessor.assess(List.of(sure("A", 40, GREEN), sure("B", 40, YELLOW)), false).flag())
                .isEqualTo(YELLOW);
    }

    @Test
    void silenceDecidesTheFlag() {
        // two of four silent after both stages: red, however well the others agree
        var red = assessor.assess(List.of(ok("A", 40, 300), ok("B", 41, 305), silent("C"), silent("D")), true);
        // one of four: green
        var green = assessor.assess(List.of(ok("A", 40, 300), ok("B", 41, 305), ok("C", 40, 300), silent("D")), true);
        // only one answer: yellow, with the count of the silent ones
        var single = assessor.assess(List.of(ok("A", 40, 300), silent("B")), false);
        // two silent without stage 2: not red
        var noStageTwo = assessor.assess(List.of(ok("A", 40, 300), silent("B"), silent("C")), false);

        assertThat(red.flag()).isEqualTo(RED);
        assertThat(red.reasons()).containsExactly("(2/4) modele bez odpowiedzi");
        assertThat(green.flag()).isEqualTo(GREEN);
        assertThat(single.flag()).isEqualTo(YELLOW);
        assertThat(single.reasons()).containsExactly("(1/2) modele bez odpowiedzi");
        assertThat(noStageTwo.flag()).isEqualTo(YELLOW);
        assertThat(assessor.assess(List.of(ok("A", 40, 300)), false).reasons())
                .containsExactly("odpowiedział tylko jeden model");
    }

    @Test
    void severalReasonsAreListedInOrder() {
        var assessment = assessor.assess(List.of(sure("A", 40, YELLOW), sure("B", 70, YELLOW), silent("C"), silent("D")),
                                         true);

        assertThat(assessment.flag()).isEqualTo(RED);
        assertThat(assessment.reasonText()).isEqualTo("Δ 27%; niska pewność modeli (A 🟡, B 🟡); (2/4) modele bez odpowiedzi");
    }

    @Test
    void anOutlierOutvotedByTheOthersIsLeftOut() {
        // the apple bite: three models say ~2 g, one answered for a whole apple
        List<ModelVerdict> verdicts = List.of(ok("G3.6 Flash", 1.6, 7), ok("G3.5 Lite", 14.2, 57), ok("Sonnet", 2.5, 11),
                                              ok("G3.7 Flash", 2.3, 10));

        var assessment = assessor.assess(verdicts, true);

        assertThat(assessor.outlier(verdicts).label()).isEqualTo("G3.5 Lite");
        assertThat(assessment.excluded()).isEqualTo("G3.5 Lite");
        assertThat(assessment.flag()).isEqualTo(GREEN);
        assertThat(assessment.reasons()).containsExactly("pominięto odstający model: G3.5 Lite");
    }

    @Test
    void noOutlierWithTwoAnswersOrWhenEveryoneAgrees() {
        // two models: nobody to outvote
        assertThat(assessor.outlier(List.of(ok("A", 2, 10), ok("B", 15, 60)))).isNull();
        // three far apart: the furthest from the median is left out even though the rest still differ
        List<ModelVerdict> apart = List.of(ok("A", 25, 170), ok("B", 40, 260), ok("C", 70, 380));
        assertThat(assessor.outlier(apart).label()).isEqualTo("C");
        assertThat(assessor.assess(apart, true).flag()).isEqualTo(YELLOW);
        // already in agreement: nothing to leave out
        assertThat(assessor.outlier(List.of(ok("A", 40, 300), ok("B", 41, 305), ok("C", 42, 310)))).isNull();
    }

    @Test
    void theOutliersConfidenceAndSilenceCountsStayWithTheRest() {
        // the left-out model is not "unsure" or "silent": it answered, just not like the others
        var assessment = assessor.assess(List.of(sure("A", 3, GREEN), sure("B", 3, GREEN), sure("C", 30, RED)), false);

        assertThat(assessment.excluded()).isEqualTo("C");
        assertThat(assessment.flag()).isEqualTo(GREEN);
    }

    @Test
    void oneOfFourRejectedIsIgnoredWhenCountingTheFlag() {
        // one silent: the flag comes from the three that answered
        assertThat(assessor.assess(List.of(sure("A", 40, GREEN), sure("B", 41, GREEN), sure("C", 40, GREEN), silent("D")),
                                   true).flag()).isEqualTo(GREEN);
        assertThat(assessor.assess(List.of(sure("A", 40, GREEN), sure("B", 41, GREEN), sure("C", 40, YELLOW), silent("D")),
                                   true).flag()).isEqualTo(GREEN); // 1 of 3 unsure
        assertThat(assessor.assess(List.of(sure("A", 40, GREEN), sure("B", 41, YELLOW), sure("C", 40, YELLOW), silent("D")),
                                   true).flag()).isEqualTo(YELLOW); // 2 of 3 unsure
        // one left out as an outlier, even with a red confidence of its own: the flag comes from the other three
        var outlier = assessor.assess(List.of(sure("A", 40, GREEN), sure("B", 41, GREEN), sure("C", 40, GREEN),
                                              sure("D", 90, RED)), true);
        assertThat(outlier.flag()).isEqualTo(GREEN);
        assertThat(outlier.reasons()).containsExactly("pominięto odstający model: D");
    }

    @Test
    void oneSilentAndOneOutlierStayGreenWhenTheRestAgree() {
        // 2 of 4 rejected, but only one is silent: not the "2 silent models = red" case
        var assessment = assessor.assess(List.of(ok("A", 40, 300), ok("B", 41, 305), ok("C", 90, 700), silent("D")), true);

        assertThat(assessment.excluded()).isEqualTo("C");
        assertThat(assessment.flag()).isEqualTo(GREEN);
        assertThat(assessment.reasons()).containsExactly("pominięto odstający model: C");
    }
}
