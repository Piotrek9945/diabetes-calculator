package pl.diabetes.calculator.report.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.model.entity.WeeklyReport;
import pl.diabetes.calculator.report.ReportFixture;
import pl.diabetes.calculator.report.ReportProperties;
import pl.diabetes.calculator.report.data.ReportData;
import pl.diabetes.calculator.report.metrics.ReportAnalyzer;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** get_previous_reports leaves out what the first message already carries. */
class PreviousReportsToolTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static WeeklyReport report(LocalDate date) {
        WeeklyReport r = new WeeklyReport();
        r.setStatus(WeeklyReport.Status.SENT);
        r.setReportDate(date);
        r.setAnalysisJson("{\"summary\":\"S" + date + "\",\"actions\":[{\"action\":\"A" + date + "\"}],"
                                  + "\"progress\":[],\"settingsRecommendations\":[],\"dietTips\":[\"D" + date + "\"],"
                                  + "\"lifestyleTips\":[],\"observations\":[]}");
        return r;
    }

    @Test
    void previousReportsSkipTheLedgerAndTheTipsAlreadyInTheFirstMessage() throws Exception {
        LocalDate last = LocalDate.of(2026, 11, 29);
        ReportData data = new ReportFixture(last, 28).glucose(t -> 120)
                                                     .build();
        List<WeeklyReport> previous = List.of(report(last), report(last.minusDays(7)), report(last.minusDays(14)));
        ReportTools tools = new ReportTools(data, new ReportAnalyzer(new ReportProperties()).analyze(data), previous);

        JsonNode rows = JSON.readTree(tools.execute("get_previous_reports", JSON.readTree("{\"count\": 3}")));

        assertThat(rows).hasSize(3);
        assertThat(rows.get(0)
                       .path("dzialaniaRozliczenieRekomendacje")
                       .asText()).isEqualTo("jak w <poprzedni_raport>");
        assertThat(rows.get(0)
                       .has("dzialania")).isFalse();
        assertThat(rows.get(0)
                       .path("podsumowanie")
                       .asText()).isEqualTo("S2026-11-29");
        assertThat(rows.get(1)
                       .path("dzialania")
                       .toString()).contains("A2026-11-22");
        assertThat(rows.get(1)
                       .path("wskazowki")
                       .asText()).isEqualTo("jak w <juz_mowilem>");
        assertThat(rows.get(2)
                       .path("wskazowkiDieta")
                       .toString()).contains("D2026-11-15");
    }
}
