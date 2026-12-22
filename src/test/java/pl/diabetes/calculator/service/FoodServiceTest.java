package pl.diabetes.calculator.service;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import pl.diabetes.calculator.cache.FoodCache;
import pl.diabetes.calculator.model.entity.Food;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.repository.FoodRepository;
import pl.diabetes.calculator.repository.MealHistoryRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class FoodServiceTest {

    private final FoodRepository repository = mock(FoodRepository.class);
    private final FoodCache cache = mock(FoodCache.class);
    private final MealHistoryRepository mealHistory = mock(MealHistoryRepository.class);
    private final FoodService service = new FoodService(repository, cache, mealHistory);

    @Test
    void addSavesOnlyCarbsAndKcalWithNewUuidAndRefreshesCache() {
        when(repository.save(any(Food.class))).thenAnswer(invocation -> invocation.getArgument(0));

        FoodItem added = service.add(List.of(" hummus ", "pasta  z ciecierzycy"), "g", 100, 14.0, 166);

        ArgumentCaptor<Food> saved = ArgumentCaptor.forClass(Food.class);
        verify(repository).save(saved.capture());
        Food food = saved.getValue();
        assertThat(UUID.fromString(food.getId())
                       .toString()).isEqualTo(food.getId());
        assertThat(food).extracting(Food::getNames, Food::getUnit, Food::getPortion, Food::getCarbs, Food::getEnergy,
                                    Food::getFat, Food::getProtein, Food::getGi)
                        .containsExactly(List.of("hummus", "pasta z ciecierzycy"), "g", 100, 14.0, 166, 0, 0, 2);
        assertThat(food.getCreatedAt()).isNotNull();
        assertThat(added.get_id()).isEqualTo(food.getId());
        assertThat(added.getName()).isEqualTo("hummus");
        assertThat(added.getNames()).containsExactly("hummus", "pasta z ciecierzycy");
        verify(cache).refresh();
    }

    @Test
    void addRejectsMissingOrWrongValues() {
        assertThatThrownBy(() -> service.add(List.of(), "g", 100, 14.0, 166)).hasMessage("Podaj nazwę posiłku");
        assertThatThrownBy(() -> service.add(List.of("hummus", " "), "g", 100, 14.0, 166)).hasMessage(
                "Nazwa posiłku nie może być pusta");
        assertThatThrownBy(() -> service.add(List.of("Hummus", "hummus"), "g", 100, 14.0, 166)).hasMessage(
                "Nazwa się powtarza: hummus");
        assertThatThrownBy(() -> service.add(List.of("hummus"), null, 100, 14.0, 166)).hasMessage("Podaj jednostkę");
        assertThatThrownBy(() -> service.add(List.of("hummus"), "g", 0, 14.0, 166)).hasMessage("Porcja musi być większa od 0");
        assertThatThrownBy(() -> service.add(List.of("hummus"), "g", 100, null, 166)).isInstanceOf(
                IllegalArgumentException.class);
        assertThatThrownBy(() -> service.add(List.of("hummus"), "g", 100, 14.0, -1)).isInstanceOf(
                IllegalArgumentException.class);
        verifyNoInteractions(repository, cache);
    }

    @Test
    void slashIsAnOrdinaryCharacterOfAName() {
        when(repository.save(any(Food.class))).thenAnswer(invocation -> invocation.getArgument(0));

        assertThat(service.add(List.of("sok jabłkowy/z jabłek"), "g", 100, 10.0, 45)
                          .getNames()).containsExactly("sok jabłkowy/z jabłek");
    }

    @Test
    void addWithoutKcalIsAllowed() {
        when(repository.save(any(Food.class))).thenAnswer(invocation -> invocation.getArgument(0));

        assertThat(service.add(List.of("woda"), "g", 100, 0.0, null)
                          .getEnergy()).isNull();
    }

    @Test
    void updateChangesTheValuesKeepsTheIdAndRefreshesCache() {
        Food existing = Food.fromNightscout(item("670fc445dac1c0246091dc51"));
        when(repository.findById("670fc445dac1c0246091dc51")).thenReturn(Optional.of(existing));
        when(repository.save(any(Food.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Optional<FoodItem> updated = service.update("670fc445dac1c0246091dc51", List.of("jabłko duże", "jabłko"),
                                                     "sztuka", 1, 15.0, 60);

        assertThat(updated).get()
                           .extracting(FoodItem::get_id, FoodItem::getNames, FoodItem::getCarbs, FoodItem::getEnergy)
                           .containsExactly("670fc445dac1c0246091dc51", List.of("jabłko duże", "jabłko"), 15.0, 60);
        assertThat(existing.getUpdatedAt()).isNotNull();
        verify(cache).refresh();
    }

    @Test
    void newMainNameRenamesTheFoodInTheMealHistory() {
        Food existing = Food.fromNightscout(item("670fc445dac1c0246091dc51"));
        when(repository.findById("670fc445dac1c0246091dc51")).thenReturn(Optional.of(existing));
        when(repository.save(any(Food.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.update("670fc445dac1c0246091dc51", List.of("jabłuszko", "jabłko"), "sztuka", 1, 10.0, 36);

        verify(mealHistory).renameFood("670fc445dac1c0246091dc51", "jabłuszko");
    }

    @Test
    void sameMainNameLeavesTheMealHistoryAlone() {
        Food existing = Food.fromNightscout(item("670fc445dac1c0246091dc51"));
        when(repository.findById("670fc445dac1c0246091dc51")).thenReturn(Optional.of(existing));
        when(repository.save(any(Food.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.update("670fc445dac1c0246091dc51", List.of("jabłko", "jabłuszko"), "sztuka", 1, 12.0, 40);

        verify(mealHistory, never()).renameFood(any(), any());
    }

    @Test
    void updateOfUnknownFoodIsEmpty() {
        when(repository.findById("nope")).thenReturn(Optional.empty());

        assertThat(service.update("nope", List.of("jabłko"), "sztuka", 1, 10.0, 36)).isEmpty();
        verify(repository, never()).save(any());
        verifyNoInteractions(cache);
    }

    @Test
    void deleteRemovesFoodAndRefreshesCache() {
        when(repository.existsById("1")).thenReturn(true);

        assertThat(service.delete("1")).isTrue();

        verify(repository).deleteById("1");
        verify(cache).refresh();
    }

    @Test
    void deleteOfUnknownFoodIsFalse() {
        assertThat(service.delete("nope")).isFalse();

        verify(repository, never()).deleteById(any());
        verifyNoInteractions(cache);
    }

    @Test
    void failedCacheRefreshDoesNotUndoTheChange() {
        when(repository.existsById("1")).thenReturn(true);
        doThrow(new RuntimeException("database down")).when(cache)
                                                      .refresh();

        assertThat(service.delete("1")).isTrue();
    }

    static FoodItem item(String id) {
        FoodItem item = new FoodItem();
        item.set_id(id);
        item.setType("food");
        item.setCategory("");
        item.setSubcategory("");
        item.setName("jabłko");
        item.setUnit("sztuka");
        item.setPortion(1);
        item.setCarbs(10.0);
        item.setFat(0);
        item.setProtein(0);
        item.setEnergy(36);
        item.setGi(2);
        item.setCreated_at("2025-02-19T11:52:39.720Z");
        return item;
    }
}
