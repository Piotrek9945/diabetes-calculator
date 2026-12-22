package pl.diabetes.calculator.cache;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.mockito.Mockito;
import org.springframework.data.domain.Sort;
import pl.diabetes.calculator.model.entity.Food;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.repository.FoodRepository;

import java.io.IOException;
import java.io.InputStream;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/** Food caches for plain unit tests, without Spring. */
public final class TestFoodCaches {

    private TestFoodCaches() {
    }

    /** The food DB as exported from production on 21.12.2026 ({@code food_list_2026-12-21.json}, names as lists). */
    public static FoodCache production() throws IOException {
        try (InputStream in = TestFoodCaches.class.getResourceAsStream("/food_list_2026-12-21.json")) {
            List<FoodItem> items = new ObjectMapper().readValue(in, new TypeReference<>() {
            });
            return of(items);
        }
    }

    public static FoodCache of(List<FoodItem> items) {
        List<Food> foods = new ArrayList<>();
        for (FoodItem item : items) {
            Food food = new Food();
            food.setId(item.get_id());
            food.getNames()
                .addAll(item.nameList());
            food.setUnit(item.getUnit());
            food.setPortion(item.getPortion());
            food.setCarbs(item.getCarbs());
            food.setEnergy(item.getEnergy());
            food.setFat(0);
            food.setProtein(0);
            if (item.getCreated_at() != null) {
                food.setCreatedAt(OffsetDateTime.parse(item.getCreated_at())
                                                .toInstant());
            }
            foods.add(food);
        }
        FoodRepository repository = Mockito.mock(FoodRepository.class);
        when(repository.findAll(any(Sort.class))).thenReturn(foods);
        FoodCache cache = new FoodCache(repository);
        cache.refresh();
        return cache;
    }
}
