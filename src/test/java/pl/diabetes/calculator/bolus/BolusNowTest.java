package pl.diabetes.calculator.bolus;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BolusNowTest {

    private static final Instant NOW = Instant.parse("2026-12-15T18:00:00Z");
    private static final Instant READING = Instant.parse("2026-12-15T17:58:30Z");

    /** A proposal with this dose; {@code noBolusNow} = the glucose rule zeroes it ({@code dose} is the usual one). */
    private static BolusProposal proposal(double dose, boolean noBolusNow) {
        return proposal(dose, noBolusNow ? 0 : 1, List.of());
    }

    /** A proposal with this safety factor (0 = cancelled) and these missing inputs. */
    private static BolusProposal proposal(double dose, double safety, List<String> missing) {
        boolean noBolusNow = safety == 0;
        BolusContext c = new BolusContext(NOW, 150, -4.0, 0.0, 0.0, 33.0, 100.0, 5.6, 100, missing, null, null, 0.0,
                                          new InsulinBalance(6.6, 37, 0, null), READING);
        return new BolusProposal("kolacja", 37, 0, 6.6, 0.9, 5.9, 1.5, 0, 0, safety,
                                 noBolusNow ? "BG 75 i spada" : safety < 1 ? "BG 90 i spada" : null, noBolusNow ? 0 : dose, c, 1, dose, 33.0);
    }

    @Test
    void doseAtLeastTheMinimumIsOkRoundedToOneDecimal() {
        BolusNow now = BolusNow.of(proposal(2.345, false), 0.5, NOW);

        assertThat(now.state()).isEqualTo(BolusNow.State.OK);
        assertThat(now.dose()).isEqualTo(2.3);
        assertThat(now.readingAt()).isEqualTo(READING.toEpochMilli());
        assertThat(now.computedAt()).isEqualTo(NOW.toEpochMilli());
    }

    @Test
    void doseBelowTheMinimumIsNone() {
        BolusNow now = BolusNow.of(proposal(0.4, false), 0.5, NOW);

        assertThat(now.state()).isEqualTo(BolusNow.State.NONE);
        assertThat(now.dose()).isEqualTo(0.4);
    }

    @Test
    void glucoseRuleBlocksTheUsualDose() {
        BolusNow now = BolusNow.of(proposal(3.1, true), 0.5, NOW);

        assertThat(now.state()).isEqualTo(BolusNow.State.BLOCKED);
        assertThat(now.dose()).isEqualTo(3.1);
    }

    @Test
    void blockedButBelowTheMinimumAnywayIsNone() {
        assertThat(BolusNow.of(proposal(0.2, true), 0.5, NOW).state()).isEqualTo(BolusNow.State.NONE);
    }

    @Test
    void noProposalIsUnavailable() {
        BolusNow now = BolusNow.of(null, 0.5, NOW);

        assertThat(now.state()).isEqualTo(BolusNow.State.UNAVAILABLE);
        assertThat(now.dose()).isNull();
        assertThat(now.readingAt()).isNull();
        assertThat(now.computedAt()).isEqualTo(NOW.toEpochMilli());
    }

    @Test
    void carriesTheGlucoseOfTheReading() {
        BolusNow now = BolusNow.of(proposal(3.1, true), 0.5, NOW);

        assertThat(now.bg()).isEqualTo(150);
        assertThat(now.delta15()).isEqualTo(-4.0);
    }

    @Test
    void doseWithoutFreshGlucoseIsNoBgAndKeepsTheDose() {
        BolusNow now = BolusNow.of(proposal(2.3, 1, List.of("CGM", "pętla")), 0.5, NOW);

        assertThat(now.state()).isEqualTo(BolusNow.State.NO_BG);
        assertThat(now.dose()).isEqualTo(2.3);
        assertThat(now.missing()).containsExactly("pętla");
    }

    @Test
    void ruleThatOnlyShrinksTheDoseIsReduced() {
        BolusNow now = BolusNow.of(proposal(1.6, 0.7, List.of()), 0.5, NOW);

        assertThat(now.state()).isEqualTo(BolusNow.State.OK);
        assertThat(now.reduced()).isTrue();
        assertThat(BolusNow.of(proposal(2.3, false), 0.5, NOW).reduced()).isFalse();
    }

    @Test
    void otherMissingInputsAreListed() {
        BolusNow now = BolusNow.of(proposal(2.3, 1, List.of("zabiegi")), 0.5, NOW);

        assertThat(now.state()).isEqualTo(BolusNow.State.OK);
        assertThat(now.missing()).containsExactly("zabiegi");
    }
}
