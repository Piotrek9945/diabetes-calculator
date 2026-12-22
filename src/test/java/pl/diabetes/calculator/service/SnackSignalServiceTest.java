package pl.diabetes.calculator.service;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.config.SnackSignalProperties;
import pl.diabetes.calculator.model.entity.MealHistory;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.repository.MealHistoryRepository;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** The watch's snack signal: its name and the 30 g / 60 min limit (docs §8.5). */
class SnackSignalServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-21T12:00:00Z");
    private static final String LIMIT = "❌ Odrzucono: limit 30 g sygnałów w ciągu godziny. Większy posiłek wpisz w aplikacji.";

    private final MealService mealService = mock(MealService.class);
    private final MealHistoryRepository repository = mock(MealHistoryRepository.class);
    private final SnackSignalService service = new SnackSignalService(mealService, repository,
                                                                       new SnackSignalProperties(),
                                                                       Clock.fixed(NOW, ZoneId.of("Europe/Warsaw")));

    private static MealHistory row(String name, int grams, Duration ago) {
        MealHistory row = mock(MealHistory.class);
        FoodItem food = new FoodItem();
        food.setName(name);
        when(row.getFoodItem()).thenReturn(food);
        when(row.getCalculatedCarbsInGrams()).thenReturn(grams);
        when(row.instant()).thenReturn(NOW.minus(ago));
        return row;
    }

    private void history(MealHistory... rows) {
        when(repository.findAllByDateAfterOrderByDateDesc(any())).thenReturn(List.of(rows));
    }

    @Test
    void nameCarriesGramsAndKind() {
        assertThat(SnackSignalService.name(10, 2))
                .isEqualTo("przekąska (sygnał z zegarka): 10 g, średni IG – ilość szacowana");
        assertThat(SnackSignalService.name(5, null)).isEqualTo("przekąska (sygnał z zegarka): 5 g – ilość szacowana");
        assertThat(SnackSignalService.name(20, 3)).isEqualTo("przekąska (sygnał z zegarka): 20 g, niski IG – ilość szacowana");
        assertThat(SnackSignalService.name(20, 1)).contains(", wysoki IG –");
    }

    @Test
    void recognisesSignals() {
        assertThat(SnackSignalService.isSignal(SnackSignalService.name(5, null))).isTrue();
        assertThat(SnackSignalService.isSignal("1 kromka Chleb")).isFalse();
        assertThat(SnackSignalService.isSignal(null)).isFalse();
    }

    @Test
    void rejectsInvalidInputWithoutSaving() {
        history();
        assertThat(service.add(31, null)).startsWith("❌");
        assertThat(service.add(0, null)).startsWith("❌");
        assertThat(service.add(10, 4)).startsWith("❌");
        assertThat(service.add(10, 0)).startsWith("❌");
        verifyNoInteractions(mealService);
    }

    @Test
    void addsThroughTheCustomMeal() {
        history(row(SnackSignalService.name(20, null), 20, Duration.ofMinutes(61)));
        when(mealService.addCustomMeal(anyString(), anyInt(), any(), any(), any())).thenReturn("✅ Dodano posiłek");
        assertThat(service.add(20, 2)).isEqualTo("✅ Dodano posiłek");
        verify(mealService).addCustomMeal(SnackSignalService.name(20, 2), 20, null, null, null);
    }

    @Test
    void rejectsWhenTheLastHourWouldExceed30g() {
        history(row(SnackSignalService.name(10, null), 10, Duration.ofMinutes(10)),
                row(SnackSignalService.name(20, null), 20, Duration.ofMinutes(5)));
        assertThat(service.add(5, null)).isEqualTo(LIMIT);
        verifyNoInteractions(mealService);
    }

    @Test
    void exactly30gIsAllowedAndOtherFoodsDoNotCount() {
        history(row(SnackSignalService.name(10, null), 10, Duration.ofMinutes(10)),
                row("150 g pizza", 42, Duration.ofMinutes(5)));
        when(mealService.addCustomMeal(anyString(), anyInt(), any(), any(), any())).thenReturn("✅ Dodano posiłek");
        assertThat(service.add(20, null)).isEqualTo("✅ Dodano posiłek");
    }
}
