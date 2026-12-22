package pl.diabetes.calculator.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import pl.diabetes.calculator.injection.InjectionEvents;
import pl.diabetes.calculator.client.NightscoutReadClient;
import pl.diabetes.calculator.report.data.ReportData;
import pl.diabetes.calculator.report.data.ReportDataLoader;
import pl.diabetes.calculator.report.health.FoodPatternAnalyzer;
import pl.diabetes.calculator.repository.HealthRecordRepository;
import pl.diabetes.calculator.repository.MealHistoryRepository;
import pl.diabetes.calculator.repository.ProfileNoteRepository;
import pl.diabetes.calculator.repository.WearableDailyRepository;
import pl.diabetes.calculator.repository.WeeklyReportRepository;
import pl.diabetes.calculator.repository.WellbeingCheckinRepository;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Food-group pattern of the monthly report from live Nightscout meals (free, read-only, no AI): for tuning the
 * {@code FoodGroup} keywords. Food names come from the treatment notes only (meal history from PostgreSQL is empty
 * here). Writes {@code build/food-patterns.json}.
 * <pre>
 * NS_LIVE_URL=https://ns.example/ ./gradlew test --tests '*LiveFoodPatternsTest' -i
 * </pre>
 */
@EnabledIfEnvironmentVariable(named = "NS_LIVE_URL", matches = ".+")
class LiveFoodPatternsTest {

    @Test
    void writesFoodPatterns() throws Exception {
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
        ReportData data = loader.load(Instant.now());
        LocalDate to = LocalDate.now(data.zone());
        LocalDate from = data.historyStart()
                             .atZone(data.zone())
                             .toLocalDate();
        FoodPatternAnalyzer.FoodPatterns p = FoodPatternAnalyzer.analyze(data.meals(), data.zone(), from, to);
        Files.writeString(Path.of("build/food-patterns.json"), new ObjectMapper()
                .enable(SerializationFeature.INDENT_OUTPUT)
                .writeValueAsString(p));
        System.out.printf("meals %d, named %d%%, classified %d%%, confidence %s%n", p.meals(), p.coveragePct(),
                          p.classifiedPct(), p.confidence());
    }
}
