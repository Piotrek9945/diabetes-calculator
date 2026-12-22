package pl.diabetes.calculator.report.metrics;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.report.ReportFixture;
import pl.diabetes.calculator.report.data.ReportData;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GlucoseMetricsCalculatorTest {

    private static final LocalDate DAY = LocalDate.of(2026, 11, 29);

    @Test
    void computesRangesGmiAndGriFromKnownDistribution() {
        // every hour: 6 readings at 100, 3 at 200, 2 at 60, 1 at 300 -> 50% in range, 25% high, 16.7% low, 8.3% very high
        ReportFixture f = new ReportFixture(DAY, 7).glucose(t -> {
            int slot = (int) ((t / ReportFixture.MIN / 5) % 12);
            return slot < 6 ? 100 : slot < 9 ? 200 : slot < 11 ? 60 : 300;
        });
        ReportData data = f.build();

        GlucoseMetrics m = GlucoseMetricsCalculator.metrics(data, data.weekStartMillis(), data.endMillis());

        assertThat(m.readings()).isEqualTo(7 * 288);
        assertThat(m.coveragePct()).isEqualTo(100.0);
        assertThat(m.inRangePct()).isEqualTo(50.0);
        assertThat(m.highPct()).isEqualTo(25.0);
        assertThat(m.lowPct()).isEqualTo(16.7);
        assertThat(m.veryHighPct()).isEqualTo(8.3);
        double mean = (6 * 100 + 3 * 200 + 2 * 60 + 300) / 12.0;
        assertThat(m.mean()).isEqualTo(Math.round(mean * 10) / 10.0);
        assertThat(m.gmi()).isEqualTo(Math.round((3.31 + 0.02392 * mean) * 10) / 10.0);
        // GRI = 3.0*0 + 2.4*16.67 + 1.6*8.33 + 0.8*25 = 73.3 -> zone D
        assertThat(m.gri()).isEqualTo(73.3);
        assertThat(m.griZone()).isEqualTo("D");
    }

    @Test
    void detectsHypoOfAtLeast15MinutesOnly() {
        ReportFixture f = new ReportFixture(DAY, 1);
        long night = f.at(DAY, 3, 0);
        long day = f.at(DAY, 14, 0);
        f.glucose(t -> (t >= night && t < night + 20 * ReportFixture.MIN) ? 60
                : (t >= day && t < day + 10 * ReportFixture.MIN) ? 65 : 120);
        ReportData data = f.build();

        List<GlucoseMetricsCalculator.GlucoseEvent> events = GlucoseMetricsCalculator.events(data.glucose(),
                                                                                             f.start.toEpochMilli(),
                                                                                             f.end.toEpochMilli(),
                                                                                             ReportFixture.ZONE);

        assertThat(events).hasSize(1);
        assertThat(events.get(0)
                         .type()).isEqualTo(GlucoseMetricsCalculator.HYPO);
        assertThat(events.get(0)
                         .durationMin()).isEqualTo(20);
        assertThat(events.get(0)
                         .start()).isEqualTo("2026-11-29 03:00");
    }

    @Test
    void reportsMissingDataAsNullsNotZeros() {
        ReportData data = new ReportFixture(DAY, 7).build();

        GlucoseMetrics m = GlucoseMetricsCalculator.metrics(data, data.weekStartMillis(), data.endMillis());

        assertThat(m.hasData()).isFalse();
        assertThat(m.inRangePct()).isNull();
        assertThat(m.gmi()).isNull();
    }
}
