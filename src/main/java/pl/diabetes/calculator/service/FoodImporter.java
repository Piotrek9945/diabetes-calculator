package pl.diabetes.calculator.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.cache.FoodCache;
import pl.diabetes.calculator.client.NightscoutReadClient;
import pl.diabetes.calculator.model.entity.Food;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.repository.FoodRepository;

import java.util.List;

/**
 * One-time copy of the Nightscout food DB into table {@code food} (AD-21). Runs at start-up only while the table is
 * empty, so after the first successful copy it does nothing. Foods keep their Nightscout identifiers, which
 * {@code meal_history._id} points to; each name is split on "/" into names. Runs after {@link FoodNameMigration}. The Nightscout collection is left as it is, as a frozen backup.
 */
@Component
@Profile("prod")
@Order(1)
@RequiredArgsConstructor
@Slf4j
public class FoodImporter implements ApplicationRunner {

    private final FoodRepository repository;
    private final NightscoutReadClient nightscoutReadClient;
    private final FoodCache foodCache;

    @Override
    public void run(ApplicationArguments args) {
        try {
            importIfEmpty();
        } catch (RuntimeException e) {
            // the app works without it (empty food DB); the next start tries again
            log.error("Copying the Nightscout food DB failed; it is tried again at the next start", e);
        }
    }

    /** @return the number of copied foods; 0 when the table already had foods */
    int importIfEmpty() {
        long existing = repository.count();
        if (existing > 0) {
            log.info("Food DB has {} foods, nothing copied from Nightscout", existing);
            return 0;
        }
        List<FoodItem> items = nightscoutReadClient.getFoodItems();
        List<Food> foods = items.stream()
                                .filter(FoodImporter::isValid)
                                .map(Food::fromNightscout)
                                .toList();
        repository.saveAll(foods);
        log.info("Copied {} foods from Nightscout into the food DB ({} skipped: no id, name, portion or unit)",
                 foods.size(), items.size() - foods.size());
        foodCache.refresh();
        return foods.size();
    }

    /** The same rule the food list used for Nightscout food, plus an id (the primary key). */
    public static boolean isValid(FoodItem item) {
        return StringUtils.isNotBlank(item.get_id()) && StringUtils.isNotBlank(item.getName())
               && item.getPortion() != null && StringUtils.isNotBlank(item.getUnit());
    }
}
