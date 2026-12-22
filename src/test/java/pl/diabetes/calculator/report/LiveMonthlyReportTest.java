package pl.diabetes.calculator.report;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import pl.diabetes.calculator.injection.InjectionEvents;
import pl.diabetes.calculator.client.NightscoutReadClient;
import pl.diabetes.calculator.model.entity.MonthlyHealthReport;
import pl.diabetes.calculator.report.agent.AgentLoop;
import pl.diabetes.calculator.report.data.ReportDataLoader;
import pl.diabetes.calculator.report.health.HealthDataLoader;
import pl.diabetes.calculator.report.health.HealthPeriod;
import pl.diabetes.calculator.repository.HealthRecordRepository;
import pl.diabetes.calculator.repository.MealHistoryRepository;
import pl.diabetes.calculator.repository.MonthlyHealthReportRepository;
import pl.diabetes.calculator.repository.ProfileNoteRepository;
import pl.diabetes.calculator.repository.SupplementDecisionRepository;
import pl.diabetes.calculator.repository.SupplementRepository;
import pl.diabetes.calculator.repository.WearableDailyRepository;
import pl.diabetes.calculator.repository.WeeklyReportRepository;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Monthly report with a real (paid, ~$1-3) Claude call on the production data, to compare efforts on the same input.
 * Reads the production PostgreSQL (the schema is not touched: {@code ddl-auto=none}; the test transaction is rolled
 * back) and live Nightscout; sends no mail and stores no report. Output: {@code build/monthly-ai-<effort>.json} and
 * {@code build/monthly-<effort>.html}.
 * <pre>
 * LIVE_AI_TEST=1 LIVE_DB_URL=jdbc:postgresql://host:5432/diabetes-calculator LIVE_DB_PASSWORD=... \
 * NS_LIVE_URL=https://ns.example/ ANTHROPIC_API_KEY=... LIVE_EFFORT=high LIVE_FROM=2026-11-09 LIVE_TO=2026-12-08 \
 * ./gradlew test --tests '*LiveMonthlyReportTest' -i
 * </pre>
 */
@EnabledIfEnvironmentVariable(named = "LIVE_AI_TEST", matches = ".+")
@EnabledIfEnvironmentVariable(named = "LIVE_DB_URL", matches = ".+")
@EnabledIfEnvironmentVariable(named = "NS_LIVE_URL", matches = ".+")
@EnabledIfEnvironmentVariable(named = "ANTHROPIC_API_KEY", matches = ".+")
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=none", "spring.jpa.show-sql=false"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class LiveMonthlyReportTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("LIVE_DB_URL"));
        registry.add("spring.datasource.username", () -> System.getenv()
                                                                .getOrDefault("LIVE_DB_USER", "postgres"));
        registry.add("spring.datasource.password", () -> System.getenv()
                                                                .getOrDefault("LIVE_DB_PASSWORD", "postgres"));
        registry.add("spring.datasource.hikari.read-only", () -> "true");
    }

    @Autowired
    WeeklyReportRepository weekly;
    @Autowired
    MonthlyHealthReportRepository monthly;
    @Autowired
    HealthRecordRepository records;
    @Autowired
    WearableDailyRepository wearable;
    @Autowired
    MealHistoryRepository meals;
    @Autowired
    ProfileNoteRepository notes;
    @Autowired
    SupplementRepository supplements;
    @Autowired
    SupplementDecisionRepository decisions;

    @Test
    void writesMonthlyReport() throws Exception {
        ReportProperties properties = LiveWeeklyReportTest.fromApplicationYml();
        String effort = System.getenv()
                              .getOrDefault("LIVE_EFFORT", properties.getMonthly()
                                                                     .getEffort());
        properties.getMonthly()
                  .setEffort(effort);
        HealthRecordTypeService types = new HealthRecordTypeService(weekly, monthly, records);
        ReportDataLoader reportLoader = new ReportDataLoader(
                NightscoutReadClient.forBaseUrl(System.getenv("NS_LIVE_URL")), LiveInjectionEvents.from(System.getenv("LOCALIZATOR_URL")), meals, notes, records, wearable, types, properties,
                mock(pl.diabetes.calculator.repository.WellbeingCheckinRepository.class),
                mock(pl.diabetes.calculator.repository.MealBolusRepository.class));
        HealthDataLoader loader = new HealthDataLoader(reportLoader, wearable, records, weekly, monthly, types,
                                                       supplements, decisions, properties);
        ReportMailSender mail = mock(ReportMailSender.class);
        MonthlyHealthReportRepository store = mock(MonthlyHealthReportRepository.class);
        when(store.save(any())).thenAnswer(i -> i.getArgument(0));
        String apiKey = System.getenv("ANTHROPIC_API_KEY");
        MonthlyHealthReportService service = new MonthlyHealthReportService(
                loader, mail, store, properties,
                p -> new AgentLoop<>(apiKey, p, MonthlyHealthReportService.DEFINITION));
        HealthPeriod period = new HealthPeriod(LocalDate.parse(System.getenv()
                                                                     .getOrDefault("LIVE_FROM", "2026-11-09")),
                                               LocalDate.parse(System.getenv()
                                                                     .getOrDefault("LIVE_TO", "2026-12-08")));

        MonthlyHealthReport report = service.generateAndSend(period);

        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
        verify(mail).send(subject.capture(), html.capture(), any());
        Files.writeString(Path.of("build/monthly-" + effort + ".html"), html.getValue());
        if (report.getAnalysisJson() != null) {
            Files.writeString(Path.of("build/monthly-ai-" + effort + ".json"), report.getAnalysisJson());
        }
        System.out.printf("%s | effort %s | status %s | cost $%.3f | error %s%n", subject.getValue(), effort,
                          report.getStatus(), report.getCostUsd(), report.getError());
    }
}
