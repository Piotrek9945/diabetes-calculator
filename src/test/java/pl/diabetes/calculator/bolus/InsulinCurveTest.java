package pl.diabetes.calculator.bolus;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.report.data.InsulinConfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** The oref exponential curve AAPS uses (Fiasp, peak 55 min, DIA 7 h here). */
class InsulinCurveTest {

    private final InsulinCurve fiasp = new InsulinCurve(55, 420);

    @Test
    void fullAtTheStartAndNothingAfterTheDia() {
        assertThat(fiasp.remaining(0)).isEqualTo(1.0);
        assertThat(fiasp.remaining(-5)).isEqualTo(1.0);
        assertThat(fiasp.remaining(420)).isEqualTo(0.0);
        assertThat(fiasp.remaining(500)).isEqualTo(0.0);
    }

    @Test
    void valuesOfTheOrefFormula() {
        assertThat(fiasp.remaining(30)).isCloseTo(0.8909, within(0.001));
        assertThat(fiasp.remaining(55)).isCloseTo(0.7230, within(0.001));
        assertThat(fiasp.remaining(120)).isCloseTo(0.3292, within(0.001));
        assertThat(fiasp.remaining(240)).isCloseTo(0.0432, within(0.001));
    }

    @Test
    void fallsAllTheWay() {
        double previous = 1.0;
        for (int minute = 1; minute <= 420; minute++) {
            double now = fiasp.remaining(minute);
            assertThat(now).isLessThanOrEqualTo(previous);
            previous = now;
        }
    }

    @Test
    void theInsulinComesFromTheProfileSwitchOnly() {
        InsulinCurve lyumjev = InsulinCurve.of(new InsulinConfig("Lyumjev", 6.0, 45, 1.0));

        assertThat(lyumjev).isEqualTo(new InsulinCurve(45, 360));
        assertThat(InsulinCurve.of(null)).isNull();
        assertThat(InsulinCurve.of(new InsulinConfig("x", null, null, null))).isNull();
    }
}
