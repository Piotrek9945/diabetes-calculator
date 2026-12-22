package pl.diabetes.calculator.cache;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.helpers.UnitParser;
import pl.diabetes.calculator.model.entity.FoodUnit;
import pl.diabetes.calculator.repository.FoodUnitRepository;

import java.util.List;

/**
 * In-memory copy of table {@code food_unit} for the query parser ({@link UnitParser}) and the AI food lookup. Loaded
 * at start-up ({@code FoodUnitSeeder}) and reloaded after every change ({@link #refresh()}).
 */
@Component
@Profile("prod")
@Slf4j
public class FoodUnitCache {

    private final FoodUnitRepository repository;

    FoodUnitCache(FoodUnitRepository repository) {
        this.repository = repository;
    }

    /** @return the units, by name */
    public List<FoodUnit> getUnits() {
        return UnitParser.getUnits();
    }

    /** Reloads the units; on failure the exception propagates and the previous ones stay. */
    public synchronized void refresh() {
        List<FoodUnit> units = repository.findAll(Sort.by("name"));
        UnitParser.setUnits(units);
        log.info("Food unit cache refreshed: {} units", units.size());
    }
}
