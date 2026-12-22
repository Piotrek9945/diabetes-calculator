package pl.diabetes.calculator.service;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import pl.diabetes.calculator.cache.FoodCache;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.repository.MealHistoryRepository;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class MealHistoryServiceTest {

    private final MealHistoryRepository repository = mock(MealHistoryRepository.class);
    private final FoodCache foodCache = mock(FoodCache.class);
    private final MealHistoryService service = new MealHistoryService(repository, foodCache);

    @Test
    void returnsRecentFoodItemsInRecentOrderFromTheFoodCache() {
        FoodItem b = new FoodItem();
        b.set_id("b");
        FoodItem a = new FoodItem();
        a.set_id("a");
        when(repository.findRecentFoodItemIds(PageRequest.of(0, 30))).thenReturn(List.of("b", "a", "deleted"));
        when(foodCache.getFoodItemsByIds(List.of("b", "a", "deleted"))).thenReturn(List.of(b, a));

        assertThat(service.getRecentFoodItems(30)).containsExactly(b, a);
    }

    @Test
    void rejectsLimitOutsideAllowedRange() {
        assertThatThrownBy(() -> service.getRecentFoodItems(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.getRecentFoodItems(MealHistoryService.MAX_RECENT_FOOD_ITEMS + 1)).isInstanceOf(
                IllegalArgumentException.class);
        verifyNoInteractions(repository, foodCache);
    }
}
