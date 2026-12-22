package pl.diabetes.calculator.photo;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EstimationPromptTest {

    @Test
    void systemPromptHasNoSpaceRunsFromLostLineContinuations() {
        assertThat(EstimationPrompt.SYSTEM).doesNotContain("   ");
    }

    @Test
    void systemPromptTellsProductLabelsFromDietLabelsApart() {
        assertThat(EstimationPrompt.SYSTEM).contains("label of a single product", "label of a whole diet",
                                                     "never mix them up", "never the daily totals");
    }

    @Test
    void labelsAreOnlyMentionedInTheUserTextWhenALabelPhotoIsGiven() {
        assertThat(EstimationPrompt.SYSTEM).contains("Only when the user text says so, the last image is a LABEL photo");
        assertThat(EstimationPrompt.userText("zupa", false, false, true)).doesNotContain("etykiet");
        assertThat(EstimationPrompt.userText("zupa", true, false, true)).doesNotContain("etykiet");
        assertThat(EstimationPrompt.userText("jogurt", false, true, true))
                .isEqualTo("Oszacuj posiłek ze zdjęć: pierwsze z góry, drugie to etykieta (nie jedzenie)."
                           + " Opis użytkownika: jogurt");
        assertThat(EstimationPrompt.userText(null, true, true, false))
                .startsWith("Oszacuj posiłek ze zdjęć: pierwsze z góry, drugie z boku, trzecie to etykieta (nie jedzenie).")
                .contains("Nie zadawaj pytań");
    }

    @Test
    void systemPromptAllowsAtMostOneNonRepeatedQuestion() {
        assertThat(EstimationPrompt.SYSTEM).contains("at most ONE question", "never ask the same thing twice");
    }

    @Test
    void answeredQuestionsAreNotToBeRepeated() {
        assertThat(EstimationPrompt.userText("zupa. Pytanie: Czy sos jest słodki? Odpowiedź: tak", false, false))
                .contains("Nie zadawaj pytań", "rozstrzygnięte pytania", "nie powtarzaj ich");
        assertThat(EstimationPrompt.userText("zupa", false, true)).doesNotContain("rozstrzygnięte");
    }

    @Test
    void systemPromptUsesTheWatchAsTheSizeReference() {
        assertThat(EstimationPrompt.SYSTEM).contains("47 mm wide", "about 37 mm", "12 mm", "flat on the table")
                                           .doesNotContain("38.1 mm", "26 cm", "taken off");
    }

    @Test
    void systemPromptHasNoOneSidedSafetyMargin() {
        // "Overestimating carbs is dangerous" pulled every estimate down (real photos 2026-12-13: -9% to -21% carbs)
        assertThat(EstimationPrompt.SYSTEM).doesNotContain("Overestimating carbs is dangerous")
                                           .contains("without a safety margin in either direction");
    }

    @Test
    void systemPromptUsesPolishValuesAndCountsCoveredFoodsInFull() {
        assertThat(EstimationPrompt.SYSTEM).contains("products sold in Poland", "never subtract fiber",
                                                     "counts in full", "not only the uncovered part");
    }

    @Test
    void systemPromptExplainsThePhotoAnglesAndTheMissingWatch() {
        assertThat(EstimationPrompt.SYSTEM).contains("camera parallel to the table", "about 45 degrees",
                                                     "divided by 0.71", "no scale");
    }
}
