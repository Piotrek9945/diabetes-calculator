package pl.diabetes.calculator.report;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.model.entity.WearableDaily;
import pl.diabetes.calculator.report.data.LoopState;
import pl.diabetes.calculator.report.data.ReportData;
import pl.diabetes.calculator.report.metrics.ReportAnalysis;
import pl.diabetes.calculator.report.metrics.ReportAnalyzer;

import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static pl.diabetes.calculator.report.ReportFixture.MIN;

class ReportHtmlLoopAndWatchTest {

    private static final LocalDate LAST = LocalDate.of(2026, 11, 29);

    @Test
    void mailAndSummaryShowLoopStateAndWatchData() {
        ReportFixture f = new ReportFixture(LAST, 28).glucose(t -> 120);
        for (long t = f.end.toEpochMilli() - 14 * ReportData.DAY; t < f.end.toEpochMilli(); t += 5 * MIN) {
            f.loopStates.add(new LoopState(t, 1.15, null, 45.0, 10.0, 100.0));
        }
        for (int d = 0; d < 7; d++) {
            WearableDaily w = new WearableDaily();
            w.setDate(LAST.minusDays(d));
            w.setSteps(9000);
            w.setSleepMinutes(400);
            w.setBpSystolic(128);
            w.setBpDiastolic(84);
            f.wearable.add(w);
        }
        ReportAnalysis a = new ReportAnalyzer(new ReportProperties()).analyze(f.build());

        String html = ReportHtmlRenderer.render(a, null, "test", null, "x.png");

        assertThat(html).contains("Zegarek (Health Connect)", "Kroki / dzień", "9000", "128/84 (7)",
                                  "autosens mediana 1,15", "dni z danymi z zegarka: 7/7");
        // the code's settings signals go to the model only, not to the mail
        assertThat(html).doesNotContain("Sygnały z danych", "profil za słaby");
        Map<String, Object> summary = a.summary();
        assertThat(summary).containsKeys("stanPetli", "zegarek");
        assertThat(summary.get("stanPetli")).isInstanceOf(Map.class);
        assertThat(summary.get("stanPetli").toString()).contains("profil za słaby");
    }
}
