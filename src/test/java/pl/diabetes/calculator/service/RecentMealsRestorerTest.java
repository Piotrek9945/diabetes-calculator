package pl.diabetes.calculator.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.cache.MealCache;
import pl.diabetes.calculator.model.CountModifier;
import pl.diabetes.calculator.model.FoodQueryResult;
import pl.diabetes.calculator.model.entity.MealHistory;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.repository.MealHistoryRepository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RecentMealsRestorerTest {

    private final MealHistoryRepository repository = mock(MealHistoryRepository.class);
    private final RecentMealsRestorer restorer = new RecentMealsRestorer(repository);

    @AfterEach
    void clear() {
        MealCache.clearMeal();
    }

    private static SingleFoodQueryResult pizza(CountModifier modifier) {
        FoodItem item = new FoodItem();
        item.set_id("1");
        item.setName("pizza");
        item.setPortion(100);
        item.setUnit("g");
        item.setCarbs(28.0);
        return new SingleFoodQueryResult(new FoodQueryResult(modifier, 130.0, item, false));
    }

    @Test
    void foodsComeBackWithTheirPortionModifierAndTime() {
        SingleFoodQueryResult original = pizza(CountModifier.BIG);
        MealHistory row = new MealHistory(original);
        row.setDate(LocalDateTime.now().minusMinutes(20));
        when(repository.findAllByDateAfterOrderByDateDesc(any())).thenReturn(List.of(row));

        restorer.run(null);

        assertThat(MealCache.getRecentFoods()).hasSize(1);
        SingleFoodQueryResult restored = MealCache.getRecentFoods().get(0);
        assertThat(restored.getId()).isEqualTo(original.getId());
        assertThat(restored.getCarbEquivalent().getGrams()).isEqualTo(original.getCarbEquivalent().getGrams());
        assertThat(restored.getAddedAt()).isBefore(java.time.Instant.now().minusSeconds(19 * 60));
        assertThat(MealCache.getMealFoods()).isEmpty(); // the open meal's WBT timer is not restored
    }

    /** 25.10.2026: 02:20 comes twice; a food added in the second pass (winter time) keeps its real time. */
    @Test
    void aFoodFromTheRepeatedHourKeepsItsTime() {
        Instant secondPass = Instant.parse("2026-10-25T01:20:00Z");
        MealHistory row = new MealHistory(pizza(CountModifier.NORMAL));
        row.setAddedAt(secondPass);
        when(repository.findAllByDateAfterOrderByDateDesc(any())).thenReturn(List.of(row));

        List<SingleFoodQueryResult> restored = restorer.restore(secondPass.plusSeconds(600));

        assertThat(restored).extracting(SingleFoodQueryResult::getAddedAt).containsExactly(secondPass);
    }

    @Test
    void rowsWithoutModifierAreNormalAndAHistoryErrorDoesNotStopTheStartup() {
        MealHistory row = new MealHistory(pizza(CountModifier.NORMAL));
        row.setCountModifier(null);
        assertThat(restorer.restore(Instant.now())).isEmpty(); // mock without rows

        when(repository.findAllByDateAfterOrderByDateDesc(any())).thenThrow(new RuntimeException("db down"));
        restorer.run(null);

        assertThat(MealCache.getRecentFoods()).isEmpty();
    }
}
