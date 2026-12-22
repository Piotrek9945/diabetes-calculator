package pl.diabetes.calculator.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.cache.FoodUnitCache;
import pl.diabetes.calculator.helpers.DefaultFoodUnits;
import pl.diabetes.calculator.repository.FoodUnitRepository;

/**
 * At start-up: fills an empty table {@code food_unit} with the {@link DefaultFoodUnits} (once, 21.12.2026, when the
 * units moved from {@code units.dict} in application.yml to the DB), then loads {@link FoodUnitCache}.
 */
@Component
@Profile("prod")
@Order(0)
@RequiredArgsConstructor
@Slf4j
public class FoodUnitSeeder implements ApplicationRunner {

    private final FoodUnitRepository repository;
    private final FoodUnitCache cache;

    @Override
    public void run(ApplicationArguments args) {
        try {
            if (repository.count() == 0) {
                repository.saveAll(DefaultFoodUnits.all());
                log.info("Table food_unit filled with {} default units", DefaultFoodUnits.all()
                                                                                         .size());
            }
            cache.refresh();
        } catch (RuntimeException e) {
            log.error("Loading the food units failed; the parser keeps the default units", e);
        }
    }
}
