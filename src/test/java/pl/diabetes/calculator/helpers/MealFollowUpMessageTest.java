package pl.diabetes.calculator.helpers;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.bolus.BolusCalculator;
import pl.diabetes.calculator.bolus.BolusContext;
import pl.diabetes.calculator.bolus.BolusProposal;
import pl.diabetes.calculator.bolus.InsulinBalance;
import pl.diabetes.calculator.bolus.MealFollowUpRule;
import pl.diabetes.calculator.report.data.LoopState;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The notification of the check after a big meal (AD-23). */
class MealFollowUpMessageTest {

    private static BolusProposal proposal(double dose) {
        BolusContext c = new BolusContext(Instant.EPOCH, 162, 22.0, 7.3, 69.0, 19.0, 100.0, 5.6, 100, List.of())
                .withBalance(new InsulinBalance(9.0, 50, 7.0, null), 0.0);
        return new BolusProposal("obiad", 50, 0, 9.0, 0.9, 8.1, 3.3, 2.3, 7.0, 1, null, dose, c, 1, dose, 19.0);
    }

    private static LoopState loop(double insulinReq) {
        return new LoopState(0, 1.0, 19.0, 19.0, 5.6, 100.0, 7.3, -1.0, 0.05, 69.0, 5.0, -3.0, 230.0, insulinReq,
                             LoopState.CLOSED_LOOP, 19.0);
    }

    @Test
    void theDoseCappedByTheLoopSaysSo() {
        String m = MealMessage.followUp(proposal(4.1), new MealFollowUpRule.Decision(true, 2.6, "wysłano", 41, 78),
                                        loop(2.55));

        List<String> lines = List.of(m.split(MessageResponseUtil.ENTER));
        assertThat(lines.get(0)).isEqualTo("📈 Kontrola po posiłku: glukoza rośnie");
        assertThat(lines.get(1)).isEqualTo("Podaj: 💉 " + BolusCalculator.format(2.6) + " IU");
        assertThat(lines.get(2)).isEqualTo("BG 162: +22 w 15 min, +41 w 30 min; pętla przewiduje 230");
        assertThat(lines.get(3)).isEqualTo("Dawka: mniejsza z kalkulatora (" + BolusCalculator.format(4.1)
                                                   + " IU) i brakującej insuliny według pętli ("
                                                   + BolusCalculator.format(2.6) + " IU)");
        assertThat(lines.get(4)).isEmpty();
        assertThat(lines.get(5)).startsWith("🧪 Sposób obliczenia: " + BolusCalculator.format(4.1) + " IU");
    }

    @Test
    void theCalculatorsDoseNeedsNoNote() {
        String m = MealMessage.followUp(proposal(1.8), new MealFollowUpRule.Decision(true, 1.8, "wysłano", 41, 78),
                                        loop(4.7));

        assertThat(m).doesNotContain("Dawka: mniejsza")
                     .contains("Podaj: 💉 " + BolusCalculator.format(1.8) + " IU");
    }
}
