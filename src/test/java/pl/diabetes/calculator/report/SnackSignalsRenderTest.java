package pl.diabetes.calculator.report;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.report.metrics.SnackSignalAnalyzer;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The report's snack signal section (docs §8.12). */
class SnackSignalsRenderTest {

    @Test
    void sectionOnlyWithSignals() {
        StringBuilder none = new StringBuilder();
        ReportHtmlRenderer.snackSignals(none, new SnackSignalAnalyzer.SnackSignals(0, Map.of(), 0, null, 0, null,
                                                                                   List.of("za mało danych"), null));
        assertThat(none).isEmpty();

        StringBuilder some = new StringBuilder();
        ReportHtmlRenderer.snackSignals(some, new SnackSignalAnalyzer.SnackSignals(3, Map.of(10, 3), 0, 0.0, 0, null,
                                                                                   List.of("za mało danych"), 0.7));
        assertThat(some.toString()).contains("Sygnały przekąsek z zegarka", "3 × 10 g", "Bez zmian w gramach sygnałów",
                                             "snack-signal.eaten-share = ");
    }
}
