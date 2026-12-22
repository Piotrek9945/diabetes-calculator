package pl.diabetes.calculator.helpers;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mockito;
import pl.diabetes.calculator.cache.TestFoodCaches;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.repository.MealHistoryRepository;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/** The food search on the food DB as it was in production on 21.12.2026. */
class FoodSearchServiceTest {

    private static FoodSearchService search;
    private static MealHistoryRepository meals;

    @BeforeAll
    static void setUp() throws Exception {
        meals = Mockito.mock(MealHistoryRepository.class);
        search = new FoodSearchService(TestFoodCaches.production(), meals);
    }

    @ParameterizedTest(name = "{0} [{1}] -> {2} [{3}]")
    @CsvSource(delimiter = ';', nullValues = "-", value = {
            // inflected forms: base forms from the dictionary
            "pierogów ruskich; sztuka; pieróg ruski; sztuka",
            "orzechów ziemnych; garść; orzeszki ziemne; garść",
            "czekolady gorzkiej; kostka; czekolada gorzka; kostka",
            "budyniu; -; budyń; porcja",
            // a typo of a word the dictionary does not know
            "knopress; -; knoppers; sztuka",
            "pryncypałek; -; Pryncypałki; sztuka",
            // several foods: the main name before a second name, pieces and portions before grams
            "chleba; -; Chleb; kromka",
            "miód; -; miód; łyżeczka",
            "zupa grzybowa; -; Zupa pieczarkowa; g",
            // "piernik" finds "piernik bez lukru"
            "piernik; -; piernik bez lukru; g"})
    void findsTheClosestFood(String query, String unit, String name, String foundUnit) {
        Optional<FoodItem> found = search.best(query, unit);
        assertThat(found).as(query)
                         .isPresent();
        assertThat(found.get()
                        .getName()).isEqualTo(name);
        assertThat(found.get()
                        .getUnit()).isEqualTo(foundUnit);
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', nullValues = "-", value = {
            // "z lukrem" is not "bez lukru"
            "piernik z lukrem; -",
            // a known word is not a typo of another one
            "pieluszek; -",
            "czekoladowiec; g",
            // every word of the query must be in the name
            "pierogi z serem i jagodami; -",
            "hdjhdhd; -"})
    void findsNothing(String query, String unit) {
        assertThat(search.best(query, unit)).as(query)
                                            .isEmpty();
    }

    @Test
    void theFoodEatenMoreOftenWinsATie() {
        List<FoodSearchService.Match> ranked = search.ranked("surówka", "g");
        assertThat(ranked).hasSizeGreaterThan(1);
        FoodSearchService.Match first = ranked.get(0);
        FoodSearchService.Match tied = ranked.stream()
                                             .skip(1)
                                             .filter(m -> Math.abs(m.score() - first.score()) < 0.001 && m.mainName())
                                             .findFirst()
                                             .orElseThrow();
        when(meals.countMealsByFood()).thenReturn(List.<Object[]>of(new Object[]{tied.food()
                                                                                     .get_id(), 5L}));
        FoodSearchService fresh = new FoodSearchService(TestFoodCachesHolder.cache, meals);
        assertThat(fresh.best("surówka", "g")
                        .orElseThrow()
                        .get_id()).isEqualTo(tied.food()
                                                 .get_id());
    }

    @Test
    void matchesTellsWhetherAQueryFindsTheNames() {
        assertThat(FoodSearchService.matches(List.of("chleb orkiszowy"), "chleba orkiszowego")).isTrue();
        assertThat(FoodSearchService.matches(List.of("tofu wędzone"), "tofu")).isTrue();
        assertThat(FoodSearchService.matches(List.of("hummus"), "pasta z ciecierzycy")).isFalse();
    }

    /** One production cache shared by the tests. */
    private static final class TestFoodCachesHolder {
        static final pl.diabetes.calculator.cache.FoodCache cache;

        static {
            try {
                cache = TestFoodCaches.production();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
