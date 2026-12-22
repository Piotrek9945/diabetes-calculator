package pl.diabetes.calculator.helpers;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.model.PreparedText;

import static org.assertj.core.api.Assertions.assertThat;

class StuckNameAndUnitFixerTest {

    @Test
    void splitsStuckCountAndUnit() {
        assertThat(StuckNameAndUnitFixer.applyIfNeeded(new PreparedText("100g pizza")).get()).isEqualTo("100 g pizza");
    }

    @Test
    void leavesDecimalCountAlone() {
        // "1.7" has no letter: used to fail with "Range [0,-1) out of bounds for length 3".
        assertThat(StuckNameAndUnitFixer.applyIfNeeded(new PreparedText("1.7 g pizza")).get()).isEqualTo("1.7 g pizza");
        assertThat(StuckNameAndUnitFixer.applyIfNeeded(new PreparedText("0.3 sztuka jabłko")).get()).isEqualTo("0.3 sztuka jabłko");
    }

    @Test
    void leavesPlainWordsAndPercentAlone() {
        assertThat(StuckNameAndUnitFixer.applyIfNeeded(new PreparedText("pizza")).get()).isEqualTo("pizza");
        assertThat(StuckNameAndUnitFixer.applyIfNeeded(new PreparedText("50% pizza")).get()).isEqualTo("50% pizza");
    }
}
