package pl.diabetes.calculator.cache;


import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.model.entity.Food;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.repository.FoodRepository;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * In-memory copy of the food DB (table {@code food}), shared by all requests and searched in Java. Loaded on first
 * use and reloaded after every change ({@link #refresh()}); the backend is the only writer, so there is no timer.
 */
@Component
@Profile("prod")
@Slf4j
public class FoodCache {

    /** Oldest first, like the Nightscout list before (sorted by date). */
    static final Sort ORDER = Sort.by(Sort.Order.asc("createdAt")
                                                .nullsFirst(), Sort.Order.asc("id"));

    private final FoodRepository repository;

    /**
     * Immutable snapshot; replaced as a whole on refresh. Null until the first successful load.
     */
    private volatile List<FoodItem> foodItems;
    /** Grows on every refresh, so the food search knows when to rebuild its index. */
    private volatile long version;

    FoodCache(FoodRepository repository) {
        this.repository = repository;
    }

    /**
     * @return a modifiable copy of the cached food list
     */
    public List<FoodItem> getFoodItems() {
        List<FoodItem> snapshot = foodItems;
        if (snapshot == null) {
            snapshot = loadIfNotLoaded();
        }
        return new ArrayList<>(snapshot);
    }

    /** @return a number that changes whenever the list is reloaded */
    public long getVersion() {
        if (foodItems == null) {
            loadIfNotLoaded();
        }
        return version;
    }

    /**
     * @return the cached food items with the given ids, in the order of {@code ids}; unknown ids are skipped
     */
    public List<FoodItem> getFoodItemsByIds(Collection<String> ids) {
        Map<String, FoodItem> byId = getFoodItems().stream()
                                                   .filter(item -> item.get_id() != null)
                                                   .collect(Collectors.toMap(FoodItem::get_id,
                                                                             Function.identity(),
                                                                             (first, second) -> first));
        return ids.stream()
                  .map(byId::get)
                  .filter(Objects::nonNull)
                  .toList();
    }

    /**
     * Reloads the list from the database. On failure the exception propagates and the previous list stays.
     */
    public synchronized void refresh() {
        foodItems = repository.findAll(ORDER)
                              .stream()
                              .map(Food::toFoodItem)
                              .toList();
        version++;
        log.info("Food cache refreshed: {} items", foodItems.size());
    }

    private synchronized List<FoodItem> loadIfNotLoaded() {
        if (foodItems == null) {
            refresh();
        }
        return foodItems;
    }
}
