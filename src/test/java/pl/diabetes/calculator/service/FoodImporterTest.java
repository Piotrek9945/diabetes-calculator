package pl.diabetes.calculator.service;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import pl.diabetes.calculator.cache.FoodCache;
import pl.diabetes.calculator.client.NightscoutReadClient;
import pl.diabetes.calculator.model.entity.Food;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.repository.FoodRepository;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class FoodImporterTest {

    private final FoodRepository repository = mock(FoodRepository.class);
    private final NightscoutReadClient client = mock(NightscoutReadClient.class);
    private final FoodCache cache = mock(FoodCache.class);
    private final FoodImporter importer = new FoodImporter(repository, client, cache);

    @Test
    @SuppressWarnings("unchecked")
    void emptyTableGetsAllValidNightscoutFoodsWithTheirIdentifiers() {
        FoodItem noUnit = FoodServiceTest.item("670fc445dac1c0246091dc52");
        noUnit.setUnit(" ");
        FoodItem noId = FoodServiceTest.item(null);
        when(client.getFoodItems()).thenReturn(List.of(FoodServiceTest.item("670fc445dac1c0246091dc51"),
                                                       FoodServiceTest.item("0364061f-8065-56f9-ad04-79f36e4e062d"),
                                                       noUnit, noId));

        assertThat(importer.importIfEmpty()).isEqualTo(2);

        ArgumentCaptor<List<Food>> saved = ArgumentCaptor.forClass(List.class);
        verify(repository).saveAll(saved.capture());
        assertThat(saved.getValue()).extracting(Food::getId)
                                    .containsExactly("670fc445dac1c0246091dc51",
                                                     "0364061f-8065-56f9-ad04-79f36e4e062d");
        Food food = saved.getValue()
                         .get(0);
        FoodItem expected = FoodServiceTest.item("670fc445dac1c0246091dc51");
        expected.setNames(List.of("jabłko"));
        assertThat(food.toFoodItem()).isEqualTo(expected);
        verify(cache).refresh();
    }

    @Test
    @SuppressWarnings("unchecked")
    void nameWithAliasesBecomesNamesInTheirOrder() {
        FoodItem egg = FoodServiceTest.item("670fc445dac1c0246091dc53");
        egg.setName("jajecznica / jajko smażone/ jajko sadzone ");
        when(client.getFoodItems()).thenReturn(List.of(egg));

        importer.importIfEmpty();

        ArgumentCaptor<List<Food>> saved = ArgumentCaptor.forClass(List.class);
        verify(repository).saveAll(saved.capture());
        assertThat(saved.getValue()
                        .get(0)
                        .getNames()).containsExactly("jajecznica", "jajko smażone", "jajko sadzone");
    }

    @Test
    void tableWithFoodsIsLeftAlone() {
        when(repository.count()).thenReturn(466L);

        assertThat(importer.importIfEmpty()).isZero();

        verifyNoInteractions(client, cache);
        verify(repository, never()).saveAll(any());
    }

    @Test
    void nightscoutFailureDoesNotStopTheStart() {
        when(client.getFoodItems()).thenThrow(new IllegalStateException("Nightscout down"));

        importer.run(null);

        verify(repository, never()).saveAll(any());
    }
}
