package pl.diabetes.calculator.cache;


import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Sort;
import pl.diabetes.calculator.model.entity.Food;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.repository.FoodRepository;
import pl.diabetes.calculator.service.FoodImporter;

import java.io.IOException;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * The food cache with the foods of {@code nightscout_food_list.json}. It reads its own repository mock, not the
 * {@code FoodRepository} bean (a {@code @MockBean} reset after each test), so a refresh after a change keeps the list.
 */
@TestConfiguration
public class MockedFoodCacheConfig {

    @Value("classpath:nightscout_food_list.json")
    Resource resourceFile;

    @Bean
    FoodCache foodCache() throws IOException {
        FoodRepository repository = Mockito.mock(FoodRepository.class);
        List<Food> foods = getMockedFoodList().stream()
                                              .filter(FoodImporter::isValid)
                                              .map(Food::fromNightscout)
                                              .toList();
        when(repository.findAll(any(Sort.class))).thenReturn(foods);
        FoodCache cache = new FoodCache(repository);
        cache.refresh();
        return cache;
    }

    private List<FoodItem> getMockedFoodList() throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        JsonNode tree = mapper.reader()
                              .readTree(resourceFile.getContentAsByteArray());
        return mapper.convertValue(tree, new TypeReference<>() {
        });
    }
}
