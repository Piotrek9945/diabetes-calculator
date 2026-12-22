package pl.diabetes.calculator.bolus;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.config.MealFollowUpProperties;
import pl.diabetes.calculator.model.nightscout.response.GlucoseEntry;
import pl.diabetes.calculator.report.data.LoopState;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The check after a big meal: an extra dose only when glucose keeps rising and the loop also sees insulin missing. */
class MealFollowUpRuleTest {

    private static final Instant NOW = Instant.parse("2026-12-17T16:02:00Z"); // 17:02 in Warsaw

    private final MealFollowUpProperties p = new MealFollowUpProperties();
    private final List<GlucoseEntry> glucose = new ArrayList<>();

    private void reading(int minutesAgo, int sgv) {
        glucose.add(new GlucoseEntry(NOW.minusSeconds(minutesAgo * 60L).toEpochMilli(), sgv, "sgv"));
    }

    /** 17.12.2026 17:02: an hour after the dinner, 87 → 162, the loop expects 230 and misses 2.55 U. */
    private void dinnerOf17December() {
        reading(180, 105);
        reading(72, 78); // the 78 before the dinner: no hypo (below 70) for this rule
        reading(62, 87);
        reading(32, 121);
        reading(30, 121);
        reading(17, 140);
        reading(15, 140);
        reading(2, 162);
    }

    private static BolusProposal proposal(int bg, double delta15, double dose, double carbsInAction,
                                          boolean noBolusNow) {
        BolusContext c = new BolusContext(NOW, bg, delta15, 7.3, 69.0, 19.0, 100.0, 5.6, 100, List.of())
                .withBalance(new InsulinBalance(carbsInAction / 5.6, carbsInAction, 7.0, null), -1.0);
        return new BolusProposal("obiad", carbsInAction, 0, carbsInAction / 5.6, 0.9, 7.0, 3.3, 2.3, 7.0,
                                 noBolusNow ? 0 : 1, noBolusNow ? "BG 79 i spada: najpierw zjedz" : null,
                                 noBolusNow ? 0 : dose, c, 1, dose, 19.0);
    }

    private static LoopState loop(Double eventualBg, Double insulinReq) {
        return new LoopState(NOW.minusSeconds(120).toEpochMilli(), 1.0, 19.0, 19.0, 5.6, 100.0, 7.3, -1.0, 0.05,
                             69.0, 5.0, -3.0, eventualBg, insulinReq, LoopState.CLOSED_LOOP, 19.0);
    }

    private MealFollowUpRule.Decision decide(BolusProposal b, LoopState loop) {
        return MealFollowUpRule.decide(b, glucose, loop, p, NOW);
    }

    @Test
    void risingAfterTheDinnerWithTheLoopSeeingInsulinMissingNotifiesTheSmallerDose() {
        dinnerOf17December();

        MealFollowUpRule.Decision d = decide(proposal(162, 22, 4.1, 50, false), loop(230.0, 2.55));

        assertThat(d.send()).isTrue();
        assertThat(d.dose()).isEqualTo(2.6);
        assertThat(d.rise30()).isEqualTo(41);
        assertThat(d.lowestBg()).isEqualTo(78);
        assertThat(d.reason()).isEqualTo("wysłano");
    }

    @Test
    void theCalculatorsDoseWhenItIsTheSmaller() {
        dinnerOf17December();

        assertThat(decide(proposal(162, 22, 1.8, 50, false), loop(230.0, 4.7)).dose()).isEqualTo(1.8);
    }

    /** 15.12.2026 14:37: 182 and rising for 30 min, but the loop expected 88 (insulin on board); it fell to 56. */
    @Test
    void noDoseWhenTheLoopExpectsTheFall() {
        reading(32, 136);
        reading(30, 136);
        reading(15, 170);
        reading(2, 182);

        MealFollowUpRule.Decision d = decide(proposal(182, 12, 4.1, 40, false), loop(88.0, 0.0));

        assertThat(d.send()).isFalse();
        assertThat(d.reason()).contains("pętla przewiduje 88");
    }

    @Test
    void noDoseWhenTheLoopSeesNoInsulinMissing() {
        dinnerOf17December();

        MealFollowUpRule.Decision d = decide(proposal(162, 22, 4.1, 50, false), loop(190.0, 0.0));

        assertThat(d.send()).isFalse();
        assertThat(d.reason()).contains("pętla nie widzi brakującej insuliny");
    }

    @Test
    void noDoseWithoutALoopRun() {
        dinnerOf17December();

        assertThat(decide(proposal(162, 22, 4.1, 50, false), null).reason()).contains("brak pętli");
    }

    /** 15.12.2026 15:20: +13 in 15 min after a fall, but the same as 30 min before: a wobble, not a rise. */
    @Test
    void noDoseForAWobble() {
        reading(30, 167);
        reading(15, 153);
        reading(2, 166);

        MealFollowUpRule.Decision d = decide(proposal(166, 13, 2.0, 30, false), loop(200.0, 1.5));

        assertThat(d.send()).isFalse();
        assertThat(d.reason()).contains("30 min");
    }

    @Test
    void noDoseBelowTheGlucoseThreshold() {
        reading(30, 95);
        reading(15, 110);
        reading(2, 125);

        MealFollowUpRule.Decision d = decide(proposal(125, 15, 3.0, 50, false), loop(250.0, 3.0));

        assertThat(d.send()).isFalse();
        assertThat(d.reason()).contains("BG 125");
    }

    @Test
    void noDoseWhenNotRisingOver15Minutes() {
        dinnerOf17December();

        assertThat(decide(proposal(162, 5, 4.1, 50, false), loop(230.0, 2.55)).send()).isFalse();
    }

    /** 12.12.2026 03:40: a rebound after treating a 39 is no meal to follow up. */
    @Test
    void noDoseAfterAHypo() {
        dinnerOf17December();
        reading(150, 39);

        MealFollowUpRule.Decision d = decide(proposal(162, 22, 4.1, 50, false), loop(230.0, 2.55));

        assertThat(d.send()).isFalse();
        assertThat(d.reason()).contains("hipo 39");
    }

    @Test
    void noDoseWhenTheGlucoseRuleBlocksIt() {
        dinnerOf17December();

        assertThat(decide(proposal(162, 22, 4.1, 50, true), loop(230.0, 2.55)).send()).isFalse();
    }

    @Test
    void noDoseBelowTheMinimum() {
        dinnerOf17December();

        MealFollowUpRule.Decision d = decide(proposal(162, 22, 4.1, 50, false), loop(230.0, 0.8));

        assertThat(d.send()).isFalse();
        assertThat(d.reason()).contains("dawka " + BolusCalculator.format(0.8));
    }

    @Test
    void noDoseWithoutCarbsInAction() {
        dinnerOf17December();

        assertThat(decide(proposal(162, 22, 4.1, 6, false), loop(230.0, 2.55)).reason())
                .contains("węglowodany w działaniu 6 g");
    }

    @Test
    void noDoseWithoutAProposal() {
        assertThat(decide(null, loop(230.0, 2.55)).reason()).isEqualTo("brak dawki (brak danych)");
    }
}
