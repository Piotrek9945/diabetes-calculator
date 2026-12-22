package pl.diabetes.calculator.cache;

import org.mockito.Mockito;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.data.domain.Sort;
import pl.diabetes.calculator.helpers.DefaultFoodUnits;
import pl.diabetes.calculator.repository.FoodUnitRepository;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/** The unit cache with the {@link DefaultFoodUnits}, read from its own repository mock (like the food cache). */
@TestConfiguration
public class MockedFoodUnitCacheConfig {

    /** The repository the cache reads; a test that adds a unit stubs it and calls {@link #reset()} afterwards. */
    public static final FoodUnitRepository REPOSITORY = Mockito.mock(FoodUnitRepository.class);

    public static void reset() {
        when(REPOSITORY.findAll(any(Sort.class))).thenReturn(DefaultFoodUnits.all());
        pl.diabetes.calculator.helpers.UnitParser.setUnits(DefaultFoodUnits.all());
    }

    @Bean
    FoodUnitCache foodUnitCache() {
        FoodUnitRepository repository = REPOSITORY;
        when(repository.findAll(any(Sort.class))).thenReturn(DefaultFoodUnits.all());
        FoodUnitCache cache = new FoodUnitCache(repository);
        cache.refresh();
        return cache;
    }
}
