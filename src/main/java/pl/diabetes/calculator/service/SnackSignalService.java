package pl.diabetes.calculator.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import pl.diabetes.calculator.config.SnackSignalProperties;
import pl.diabetes.calculator.model.entity.MealHistory;
import pl.diabetes.calculator.repository.MealHistoryRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

/**
 * A small snack signalled from the watch (docs §8.5, AD-24): logs fixed approximate carbs (5 / 10 / 15 / 20 g on the watch)
 * as a custom meal, so the loop sees COB before the CGM shows the rise. The name marks it as a signal with an estimated
 * amount, for the reports. Valid signals of the last {@code snack-signal.window} plus this one may not exceed
 * {@code snack-signal.max-grams}; an undone signal has no history row, so it does not count.
 */
@Service
public class SnackSignalService {

    public static final String PREFIX = "przekąska (sygnał z zegarka)";
    private static final List<String> KINDS = List.of("wysoki IG", "średni IG", "niski IG");
    private static final String ERROR = "❌ ";

    private final MealService mealService;
    private final MealHistoryRepository mealHistoryRepository;
    private final SnackSignalProperties properties;
    private final Clock clock;

    @Autowired
    public SnackSignalService(MealService mealService, MealHistoryRepository mealHistoryRepository,
                              SnackSignalProperties properties) {
        this(mealService, mealHistoryRepository, properties, Clock.systemUTC());
    }

    public SnackSignalService(MealService mealService, MealHistoryRepository mealHistoryRepository,
                              SnackSignalProperties properties, Clock clock) {
        this.mealService = mealService;
        this.mealHistoryRepository = mealHistoryRepository;
        this.properties = properties;
        this.clock = clock;
    }

    /** {@code przekąska (sygnał z zegarka): 10 g, wysoki IG – ilość szacowana}; {@code gi} 1-3 or null. */
    public static String name(int grams, Integer gi) {
        String kind = gi == null ? "" : ", " + KINDS.get(gi - 1);
        return "%s: %d g%s – ilość szacowana".formatted(PREFIX, grams, kind);
    }

    public static boolean isSignal(String foodName) {
        return foodName != null && foodName.startsWith(PREFIX);
    }

    public synchronized String add(int grams, Integer gi) {
        int max = properties.getMaxGrams();
        if (grams < 1 || grams > max) {
            return ERROR + "Odrzucono: sygnał musi mieć od 1 do %d g".formatted(max);
        }
        if (gi != null && (gi < 1 || gi > KINDS.size())) {
            return ERROR + "Odrzucono: indeks glikemiczny musi być 1 (wysoki), 2 (średni) albo 3 (niski)";
        }
        if (recentSignalGrams() + grams > max) {
            return ERROR + "Odrzucono: limit %d g sygnałów w ciągu godziny. Większy posiłek wpisz w aplikacji."
                    .formatted(max);
        }
        return mealService.addCustomMeal(name(grams, gi), grams, null, null, null);
    }

    /** Grams of the valid signals of the last {@code snack-signal.window}. */
    public int recentSignalGrams() {
        Instant from = clock.instant()
                            .minus(properties.getWindow());
        // the local date column is only a pre-filter (an hour of slack for the clock change); the instant decides
        LocalDateTime localFrom = LocalDateTime.ofInstant(from.minusSeconds(3600), ZoneId.systemDefault());
        return mealHistoryRepository.findAllByDateAfterOrderByDateDesc(localFrom)
                                    .stream()
                                    .filter(row -> row.getFoodItem() != null && isSignal(row.getFoodItem()
                                                                                            .getName()))
                                    .filter(row -> row.instant() != null && row.instant()
                                                                               .isAfter(from))
                                    .mapToInt(SnackSignalService::grams)
                                    .sum();
    }

    private static int grams(MealHistory row) {
        return row.getCalculatedCarbsInGrams() == null ? 0 : row.getCalculatedCarbsInGrams();
    }
}
