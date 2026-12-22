package pl.diabetes.calculator.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import pl.diabetes.calculator.injection.InjectionEvents;
import pl.diabetes.calculator.client.NightscoutReadClient;
import pl.diabetes.calculator.report.data.ReportData;
import pl.diabetes.calculator.report.data.ReportDataLoader;
import pl.diabetes.calculator.report.metrics.ReportAnalysis;
import pl.diabetes.calculator.report.metrics.ReportAnalyzer;
import pl.diabetes.calculator.repository.HealthRecordRepository;
import pl.diabetes.calculator.repository.MealHistoryRepository;
import pl.diabetes.calculator.repository.ProfileNoteRepository;
import pl.diabetes.calculator.repository.WearableDailyRepository;
import pl.diabetes.calculator.repository.WeeklyReportRepository;
import pl.diabetes.calculator.repository.WellbeingCheckinRepository;
import pl.diabetes.calculator.report.chart.DailyProfileChart;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Report preview from live Nightscout data, without AI and without mail (free, read-only). Writes
 * {@code build/report-preview.html}, {@code build/report-summary.json} and {@code build/report-loop.json} (AAPS loop
 * state per 3-hour block and day). Meal history, notes and lab results from
 * PostgreSQL are empty here.
 * <pre>
 * NS_LIVE_URL=https://ns.example/ ./gradlew test --tests '*LiveReportPreviewTest' -i
 * </pre>
 * Optional {@code LOCALIZATOR_URL} for the injection localizator.
 */
@EnabledIfEnvironmentVariable(named = "NS_LIVE_URL", matches = ".+")
class LiveReportPreviewTest {

    @Test
    void writesPreview() throws Exception {
        ReportProperties properties = new ReportProperties();
        MealHistoryRepository meals = mock(MealHistoryRepository.class);
        when(meals.findAllByDateBetween(any(), any())).thenReturn(List.of());
        ProfileNoteRepository notes = mock(ProfileNoteRepository.class);
        when(notes.findAll()).thenReturn(List.of());
        HealthRecordRepository records = mock(HealthRecordRepository.class);
        when(records.findAllByOrderByDateAsc()).thenReturn(List.of());
        WearableDailyRepository wearable = mock(WearableDailyRepository.class);
        when(wearable.findAllByDateBetweenOrderByDateAsc(any(), any())).thenReturn(List.of());
        ReportDataLoader loader = new ReportDataLoader(NightscoutReadClient.forBaseUrl(System.getenv("NS_LIVE_URL")),
                                                       LiveInjectionEvents.from(System.getenv("LOCALIZATOR_URL")), meals, notes,
                                                       records, wearable,
                                                       new HealthRecordTypeService(mock(WeeklyReportRepository.class)),
                                                       properties, mock(WellbeingCheckinRepository.class),
                                                       mock(pl.diabetes.calculator.repository.MealBolusRepository.class));
        long t0 = System.currentTimeMillis();
        ReportData data = loader.load(Instant.now());
        long t1 = System.currentTimeMillis();
        ReportAnalysis analysis = new ReportAnalyzer(properties).analyze(data);
        long t2 = System.currentTimeMillis();
        byte[] chart = DailyProfileChart.render(analysis.hourly(), "Profil dobowy");
        String html = ReportHtmlRenderer.render(analysis, null, "podgląd bez AI", null,
                                                "data:image/png;base64," + Base64.getEncoder()
                                                                                 .encodeToString(chart));
        Files.writeString(Path.of("build/report-preview.html"), html);
        Files.write(Path.of("build/report-chart.png"), chart);
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
                                                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                                                .enable(SerializationFeature.INDENT_OUTPUT);
        Files.writeString(Path.of("build/report-summary.json"), mapper.writeValueAsString(analysis.summary()));
        Files.writeString(Path.of("build/report-meals.json"), mapper.writeValueAsString(analysis.meals()));
        Files.writeString(Path.of("build/report-loop.json"), mapper.writeValueAsString(analysis.loop()));
        Files.writeString(Path.of("build/report-wbt.json"), mapper.writeValueAsString(analysis.wbtCalibration()));
        // raw carb treatments, for checking how meal episodes were built
        Files.writeString(Path.of("build/report-carb-treatments.json"), mapper.writeValueAsString(
                data.treatments()
                    .stream()
                    .filter(t -> t.getCarbs() != null && t.getCarbs() > 0)
                    .map(t -> java.util.Map.of("date", Instant.ofEpochMilli(t.getDate())
                                                              .atZone(data.zone())
                                                              .toLocalDateTime()
                                                              .toString(), "carbs", t.getCarbs(), "duration",
                                               String.valueOf(t.getDuration()), "notes",
                                               String.valueOf(t.getNotes()), "app", String.valueOf(t.getApp())))
                    .toList()));
        System.out.printf("load %d ms, analyze %d ms, summary %d chars%n", t1 - t0, t2 - t1,
                          mapper.writeValueAsString(analysis.summary())
                                .length());
    }
}
