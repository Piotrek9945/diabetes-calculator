package pl.diabetes.calculator.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pl.diabetes.calculator.cache.FoodCache;
import pl.diabetes.calculator.helpers.UnitParser;
import pl.diabetes.calculator.model.entity.Food;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.repository.FoodRepository;
import pl.diabetes.calculator.repository.MealHistoryRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Changes to the food DB (table {@code food}, docs §8.4). Every change reloads {@link FoodCache}, so the food search
 * sees it at once. By the owner's convention a food has only carbs and kcal: fat and protein are always 0.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class FoodService {

    private final FoodRepository repository;
    private final FoodCache foodCache;
    private final MealHistoryRepository mealHistoryRepository;

    public Optional<FoodItem> get(String id) {
        return repository.findById(id)
                         .map(Food::toFoodItem);
    }

    /**
     * @return the new food with its id
     * @throws IllegalArgumentException when a value is missing or wrong (Polish message)
     */
    public FoodItem add(List<String> names, String unit, Integer portion, Double carbs, Integer energy) {
        List<String> cleanNames = cleanNames(names);
        validate(unit, portion, carbs, energy);
        Food food = repository.save(Food.create(cleanNames, unit.trim(), portion, oneDecimal(carbs), energy, Instant.now()));
        log.info("Food {} added to the food DB as {}", food.getNames(), food.getId());
        refreshCache();
        return food.toFoodItem();
    }

    /** Number of meals in the history with this food: those a change of the main name renames. */
    public long mealCount(String id) {
        return mealHistoryRepository.countByFoodItem__id(id);
    }

    /**
     * Changes names, unit, portion, carbs and kcal. Meals already in the history keep the values they were added with,
     * except the name: when the main (first) name changes, every meal of this food gets the new one, in the same
     * transaction, because the reports group meals by name (AD-22).
     *
     * @return the changed food; empty when there is no food with this id
     * @throws IllegalArgumentException when a value is missing or wrong (Polish message)
     */
    @Transactional
    public Optional<FoodItem> update(String id, List<String> names, String unit, Integer portion, Double carbs,
                                     Integer energy) {
        List<String> cleanNames = cleanNames(names);
        validate(unit, portion, carbs, energy);
        Optional<Food> found = repository.findById(id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Food food = found.get();
        String oldMainName = food.getNames()
                                 .isEmpty() ? null : food.getNames()
                                                         .get(0);
        food.setValues(cleanNames, unit.trim(), portion, oneDecimal(carbs), energy);
        food.setUpdatedAt(Instant.now());
        food = repository.save(food);
        log.info("Food {} changed: {}", id, food.getNames());
        String mainName = cleanNames.get(0);
        if (!mainName.equals(oldMainName)) {
            int renamed = mealHistoryRepository.renameFood(id, mainName);
            log.info("Main name of food {} changed from '{}' to '{}': {} meals in the history renamed", id,
                     oldMainName, mainName, renamed);
        }
        refreshCache();
        return Optional.of(food.toFoodItem());
    }

    /**
     * Removes the food for good. Meals already in the history keep their copy of it.
     *
     * @return false when there is no food with this id
     */
    public boolean delete(String id) {
        if (!repository.existsById(id)) {
            return false;
        }
        repository.deleteById(id);
        log.info("Food {} deleted from the food DB", id);
        refreshCache();
        return true;
    }

    private void refreshCache() {
        try {
            foodCache.refresh();
        } catch (RuntimeException e) {
            // the change is saved; the next change or restart reloads the list
            log.error("Food cache refresh after a change failed", e);
        }
    }

    /**
     * The names trimmed (inner spaces normalized), in their order. At least one; none blank, no two equal ignoring
     * case. A "/" is an ordinary character of a name.
     */
    static List<String> cleanNames(List<String> names) {
        if (names == null || names.isEmpty()) {
            throw new IllegalArgumentException("Podaj nazwę posiłku");
        }
        List<String> clean = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String name : names) {
            String text = StringUtils.normalizeSpace(name);
            if (StringUtils.isEmpty(text)) {
                throw new IllegalArgumentException("Nazwa posiłku nie może być pusta");
            }
            if (!seen.add(text.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("Nazwa się powtarza: " + text);
            }
            clean.add(text);
        }
        return clean;
    }

    /** The food DB keeps carbs with one decimal place. */
    static double oneDecimal(double value) {
        return Math.round(value * 10) / 10.0;
    }

    private static void validate(String unit, Integer portion, Double carbs, Integer energy) {
        if (StringUtils.isBlank(unit)) {
            throw new IllegalArgumentException("Podaj jednostkę");
        }
        if (UnitParser.getUnits()
                      .stream()
                      .noneMatch(known -> known.getName()
                                               .equals(unit.trim()))) {
            throw new IllegalArgumentException("Nie ma jednostki „" + unit.trim() + "”; dodaj ją w Statystyki → Inne");
        }
        if (portion == null || portion <= 0) {
            throw new IllegalArgumentException("Porcja musi być większa od 0");
        }
        if (carbs == null || carbs < 0) {
            throw new IllegalArgumentException("Węglowodany muszą być liczbą nie mniejszą niż 0");
        }
        if (energy != null && energy < 0) {
            throw new IllegalArgumentException("Kalorie nie mogą być ujemne");
        }
    }
}
