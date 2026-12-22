package pl.diabetes.calculator.report;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;
import pl.diabetes.calculator.injection.InjectionEvents;
import pl.diabetes.calculator.client.NightscoutReadClient;
import pl.diabetes.calculator.model.entity.WeeklyReport;
import pl.diabetes.calculator.report.agent.ReportAgent;
import pl.diabetes.calculator.report.data.ReportDataLoader;
import pl.diabetes.calculator.report.metrics.ReportAnalyzer;
import pl.diabetes.calculator.repository.HealthRecordRepository;
import pl.diabetes.calculator.repository.MealHistoryRepository;
import pl.diabetes.calculator.repository.ProfileNoteRepository;
import pl.diabetes.calculator.repository.WearableDailyRepository;
import pl.diabetes.calculator.repository.WeeklyReportRepository;
import pl.diabetes.calculator.repository.WellbeingCheckinRepository;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Full report with a real (paid, ~$0.3-1) Claude call on live Nightscout data. Settings ({@code report.*}: patient,
 * {@code aaps}, model) come from application.yml. Meal history, notes, lab results and watch data live in the
 * production PostgreSQL and are empty here. No mail is sent and nothing is stored:
 * the HTML goes to {@code build/report.html}, the AI JSON to {@code build/report-ai.json}.
 * {@code LIVE_SAMPLE_LAB=1} adds sample lab results (see {@link #sampleLabResults}) to check that the agent does
 * not recommend tests that are up to date.
 * <pre>
 * LIVE_AI_TEST=1 NS_LIVE_URL=https://ns.example/ ANTHROPIC_API_KEY=... ./gradlew test --tests '*LiveWeeklyReportTest' -i
 * </pre>
 */
@EnabledIfEnvironmentVariable(named = "LIVE_AI_TEST", matches = ".+")
@EnabledIfEnvironmentVariable(named = "NS_LIVE_URL", matches = ".+")
@EnabledIfEnvironmentVariable(named = "ANTHROPIC_API_KEY", matches = ".+")
class LiveWeeklyReportTest {

    @Test
    void writesFullReport() throws Exception {
        ReportProperties properties = fromApplicationYml();
        // LIVE_EFFORT=medium|high|xhigh compares efforts on the same data (output build/report-ai-<effort>.json)
        String effort = System.getenv("LIVE_EFFORT");
        if (effort != null && !effort.isBlank()) {
            properties.setEffort(effort);
        }
        String suffix = effort == null || effort.isBlank() ? "" : "-" + effort;
        MealHistoryRepository meals = mock(MealHistoryRepository.class);
        when(meals.findAllByDateBetween(any(), any())).thenReturn(List.of());
        ProfileNoteRepository notes = mock(ProfileNoteRepository.class);
        when(notes.findAll()).thenReturn(List.of());
        HealthRecordRepository records = mock(HealthRecordRepository.class);
        when(records.findAllByOrderByDateAsc()).thenReturn(
                System.getenv("LIVE_SAMPLE_LAB") == null ? List.of() : sampleLabResults(java.time.LocalDate.now()));
        WearableDailyRepository wearable = mock(WearableDailyRepository.class);
        when(wearable.findAllByDateBetweenOrderByDateAsc(any(), any())).thenReturn(List.of());
        WeeklyReportRepository reports = mock(WeeklyReportRepository.class);
        when(reports.save(any())).thenAnswer(i -> i.getArgument(0));
        ReportMailSender mail = mock(ReportMailSender.class);
        ReportDataLoader loader = new ReportDataLoader(NightscoutReadClient.forBaseUrl(System.getenv("NS_LIVE_URL")),
                                                       LiveInjectionEvents.from(System.getenv("LOCALIZATOR_URL")), meals, notes,
                                                       records, wearable,
                                                       new HealthRecordTypeService(mock(WeeklyReportRepository.class)),
                                                       properties, mock(WellbeingCheckinRepository.class),
                                                       mock(pl.diabetes.calculator.repository.MealBolusRepository.class));
        String apiKey = System.getenv("ANTHROPIC_API_KEY");
        WeeklyReportService service = new WeeklyReportService(loader, new ReportAnalyzer(properties), mail, reports,
                                                              null, null, properties, p -> new ReportAgent(apiKey, p));

        WeeklyReport report = service.generateAndSend(Instant.now());

        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<byte[]> chart = ArgumentCaptor.forClass(byte[].class);
        verify(mail).send(subject.capture(), html.capture(), chart.capture());
        Files.write(Path.of("build/report-chart.png"), chart.getValue());
        Files.writeString(Path.of("build/report.html"), html.getValue()
                                                            .replace("cid:" + ReportMailSender.CHART_CID,
                                                                     "report-chart.png"));
        if (report.getAnalysisJson() != null) {
            Files.writeString(Path.of("build/report-ai" + suffix + ".json"), report.getAnalysisJson());
        }
        System.out.printf("%s | effort %s | status %s | cost $%.3f | error %s%n", subject.getValue(),
                          properties.getEffort(), report.getStatus(), report.getCostUsd(), report.getError());
    }

    /**
     * HbA1c, lipids, eGFR and UACR done 3 months ago, eye and foot exam 2 months ago: every lab test is up to date and
     * the next lab visit is when HbA1c falls due (3 months from now), so the report should not ask for any lab test now.
     */
    static List<pl.diabetes.calculator.model.entity.HealthRecord> sampleLabResults(java.time.LocalDate today) {
        java.time.LocalDate lab = today.minusMonths(3);
        java.time.LocalDate doctor = today.minusMonths(2);
        return List.of(sample("HBA1C", 6.9, lab), sample("LDL", 95.0, lab), sample("HDL", 55.0, lab),
                       sample("TG", 110.0, lab), sample("EGFR", 98.0, lab), sample("UACR", 12.0, lab),
                       sample("TSH", 1.8, lab), sample("EYE_EXAM", null, doctor),
                       sample("FOOT_EXAM", null, doctor));
    }

    private static pl.diabetes.calculator.model.entity.HealthRecord sample(String type, Double value,
                                                                           java.time.LocalDate date) {
        var r = new pl.diabetes.calculator.model.entity.HealthRecord();
        r.setType(pl.diabetes.calculator.model.entity.HealthRecordType.valueOf(type));
        r.setValue(value);
        r.setUnit(r.getType()
                   .getDefaultUnit());
        r.setDate(date);
        r.setNote("przykładowy wynik (test)");
        return r;
    }

    /** {@code report.*} of application.yml (patient facts, {@code aaps}, model...), placeholders at their defaults. */
    static ReportProperties fromApplicationYml() throws Exception {
        var sources = new org.springframework.boot.env.YamlPropertySourceLoader().load(
                "application.yml", new org.springframework.core.io.ClassPathResource("application.yml"));
        var binder = new org.springframework.boot.context.properties.bind.Binder(
                org.springframework.boot.context.properties.source.ConfigurationPropertySources.from(sources),
                new org.springframework.boot.context.properties.bind.PlaceholdersResolver() {
                    private final org.springframework.util.PropertyPlaceholderHelper helper =
                            new org.springframework.util.PropertyPlaceholderHelper("${", "}", ":", true);

                    @Override
                    public Object resolvePlaceholders(Object value) {
                        return value instanceof String text ? helper.replacePlaceholders(text, System::getenv)
                                : value;
                    }
                });
        return binder.bind("report", ReportProperties.class)
                     .orElseGet(ReportProperties::new);
    }
}
