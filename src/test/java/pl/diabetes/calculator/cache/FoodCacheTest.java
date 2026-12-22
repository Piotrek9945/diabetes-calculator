package pl.diabetes.calculator.cache;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;
import pl.diabetes.calculator.model.entity.Food;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.repository.FoodRepository;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class FoodCacheTest {

    private final FoodRepository repository = mock(FoodRepository.class);
    private final FoodCache cache = new FoodCache(repository);

    static Food food(String id, String name) {
        Food food = new Food();
        food.setId(id);
        food.setValues(List.of(name), "g", 100, 10, 50);
        return food;
    }

    @Test
    void loadsOnFirstUseAndServesLaterCallsFromMemory() {
        when(repository.findAll(any(Sort.class))).thenReturn(List.of(food("1", "jabłko")));

        assertThat(cache.getFoodItems()).extracting(FoodItem::getName)
                                        .containsExactly("jabłko");
        assertThat(cache.getFoodItems()).extracting(FoodItem::getName)
                                        .containsExactly("jabłko");
        verify(repository, times(1)).findAll(any(Sort.class));
    }

    @Test
    void readsOldestFirst() {
        when(repository.findAll(any(Sort.class))).thenReturn(List.of());

        cache.refresh();

        verify(repository).findAll(FoodCache.ORDER);
    }

    @Test
    void servesFoodsInTheFormerNightscoutShape() {
        when(repository.findAll(any(Sort.class))).thenReturn(List.of(food("670fc445dac1c0246091dc51", "jabłko")));

        FoodItem item = cache.getFoodItems()
                             .get(0);

        assertThat(item.get_id()).isEqualTo("670fc445dac1c0246091dc51");
        assertThat(item.getType()).isEqualTo("food");
        assertThat(item).extracting(FoodItem::getUnit, FoodItem::getPortion, FoodItem::getCarbs, FoodItem::getEnergy)
                        .containsExactly("g", 100, 10.0, 50);
    }

    @Test
    void servesTheNamesInTheirOrderAndTheFirstAsTheMainName() {
        Food food = food("1", "jajko");
        food.setValues(List.of("jajko", "jajo", "jajko kurze"), "sztuka", 1, 0, 70);
        when(repository.findAll(any(Sort.class))).thenReturn(List.of(food));

        FoodItem item = cache.getFoodItems()
                             .get(0);

        assertThat(item.getNames()).containsExactly("jajko", "jajo", "jajko kurze");
        assertThat(item.getName()).isEqualTo("jajko");
    }

    @Test
    void refreshReplacesTheList() {
        when(repository.findAll(any(Sort.class))).thenReturn(List.of(food("1", "jabłko")),
                                                             List.of(food("1", "jabłko"), food("2", "gruszka")));
        cache.getFoodItems();

        cache.refresh();

        assertThat(cache.getFoodItems()).extracting(FoodItem::get_id)
                                        .containsExactly("1", "2");
    }

    @Test
    void failedRefreshKeepsThePreviousList() {
        when(repository.findAll(any(Sort.class))).thenReturn(List.of(food("1", "jabłko")))
                                                 .thenThrow(new RuntimeException("database down"));
        cache.getFoodItems();

        assertThatThrownBy(cache::refresh).hasMessageContaining("database down");
        assertThat(cache.getFoodItems()).extracting(FoodItem::get_id)
                                        .containsExactly("1");
    }

    @Test
    void firstLoadFailurePropagatesAndIsRetriedOnNextUse() {
        when(repository.findAll(any(Sort.class))).thenThrow(new RuntimeException("database down"))
                                                 .thenReturn(List.of(food("1", "jabłko")));

        assertThatThrownBy(cache::getFoodItems).hasMessageContaining("database down");
        assertThat(cache.getFoodItems()).extracting(FoodItem::get_id)
                                        .containsExactly("1");
    }

    @Test
    void returnedListCannotModifyTheCache() {
        when(repository.findAll(any(Sort.class))).thenReturn(List.of(food("1", "jabłko")));
        cache.getFoodItems()
             .clear();

        assertThat(cache.getFoodItems()).hasSize(1);
    }

    @Test
    void findsFoodItemsByIdKeepingRequestedOrderAndSkippingUnknown() {
        when(repository.findAll(any(Sort.class))).thenReturn(
                List.of(food("1", "jabłko"), food("2", "gruszka"), food("3", "śliwka")));

        assertThat(cache.getFoodItemsByIds(List.of("3", "missing", "1"))).extracting(FoodItem::get_id)
                                                                         .containsExactly("3", "1");
    }
}
