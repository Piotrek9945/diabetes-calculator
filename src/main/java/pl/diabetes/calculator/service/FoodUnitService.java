package pl.diabetes.calculator.service;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pl.diabetes.calculator.cache.FoodCache;
import pl.diabetes.calculator.cache.FoodUnitCache;
import pl.diabetes.calculator.helpers.PolishWords;
import pl.diabetes.calculator.helpers.UnitParser;
import pl.diabetes.calculator.model.entity.Food;
import pl.diabetes.calculator.model.entity.FoodUnit;
import pl.diabetes.calculator.repository.FoodRepository;
import pl.diabetes.calculator.repository.FoodUnitRepository;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The units of the food DB (table {@code food_unit}, docs §8.4): listed with the number of foods using each, added,
 * changed (a new name is written into every food of the unit) and deleted when no food uses them. Every change
 * reloads {@link FoodUnitCache}, so the query parser sees it at once.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class FoodUnitService {

    static final int MAX_LENGTH = 50;

    private final FoodUnitRepository repository;
    private final FoodRepository foodRepository;
    private final FoodUnitCache cache;
    private final FoodCache foodCache;

    public record UnitWithCount(FoodUnit unit, long foodCount) {
    }

    /** Thrown when a unit to delete is used by foods; {@link #getFoods()} are their main names. */
    @Getter
    public static class UnitInUseException extends RuntimeException {
        private final List<String> foods;

        public UnitInUseException(String unit, List<String> foods) {
            super("Jednostka „" + unit + "” jest używana przez: " + String.join(", ", foods));
            this.foods = foods;
        }
    }

    public List<UnitWithCount> list() {
        Map<String, Long> counts = new HashMap<>();
        for (Object[] row : foodRepository.countByUnit()) {
            counts.put((String) row[0], ((Number) row[1]).longValue());
        }
        return repository.findAll()
                         .stream()
                         .sorted(Comparator.comparing(FoodUnit::getName))
                         .map(unit -> new UnitWithCount(unit, counts.getOrDefault(unit.getName(), 0L)))
                         .toList();
    }

    public boolean exists(String name) {
        return name != null && UnitParser.getUnits()
                                         .stream()
                                         .anyMatch(unit -> unit.getName()
                                                               .equals(name));
    }

    /**
     * @throws IllegalArgumentException when a value is missing or wrong, or the unit exists (Polish message)
     */
    public FoodUnit add(String name, String plural, Collection<String> forms) {
        FoodUnit unit = clean(name, plural, forms);
        if (repository.existsById(unit.getName())) {
            throw new IllegalArgumentException("Jednostka „" + unit.getName() + "” już jest");
        }
        checkNoClash(unit, null);
        FoodUnit saved = repository.save(unit);
        log.info("Food unit {} added (plural {}, forms {})", saved.getName(), saved.getPlural(), saved.getForms());
        refresh(false);
        return saved;
    }

    /**
     * Changes the unit {@code oldName}; a new name is also written into every food of the unit, in one transaction.
     * Meals already in the history keep the unit they were added with.
     *
     * @return empty when there is no such unit
     * @throws IllegalArgumentException when a value is missing or wrong (Polish message)
     */
    @Transactional
    public Optional<FoodUnit> update(String oldName, String name, String plural, Collection<String> forms) {
        Optional<FoodUnit> found = repository.findById(oldName);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        FoodUnit unit = clean(name, plural, forms);
        checkNoClash(unit, oldName);
        boolean renamed = !unit.getName()
                               .equals(oldName);
        if (renamed) {
            if (repository.existsById(unit.getName())) {
                throw new IllegalArgumentException("Jednostka „" + unit.getName() + "” już jest");
            }
            FoodUnit saved = repository.save(unit);
            int foods = foodRepository.renameUnit(oldName, unit.getName());
            repository.deleteById(oldName);
            log.info("Food unit {} renamed to {}: {} foods changed", oldName, unit.getName(), foods);
            refresh(true);
            return Optional.of(saved);
        }
        FoodUnit existing = found.get();
        existing.setPlural(unit.getPlural());
        existing.getForms()
                .clear();
        existing.getForms()
                .addAll(unit.getForms());
        FoodUnit saved = repository.save(existing);
        log.info("Food unit {} changed (plural {}, forms {})", saved.getName(), saved.getPlural(), saved.getForms());
        refresh(false);
        return Optional.of(saved);
    }

    /**
     * @return false when there is no such unit
     * @throws UnitInUseException when foods use the unit
     */
    public boolean delete(String name) {
        if (!repository.existsById(name)) {
            return false;
        }
        List<String> foods = foodRepository.findByUnit(name)
                                           .stream()
                                           .map(Food::getNames)
                                           .filter(names -> !names.isEmpty())
                                           .map(names -> names.get(0))
                                           .sorted()
                                           .toList();
        if (!foods.isEmpty()) {
            throw new UnitInUseException(name, foods);
        }
        repository.deleteById(name);
        log.info("Food unit {} deleted", name);
        refresh(false);
        return true;
    }

    static FoodUnit clean(String name, String plural, Collection<String> forms) {
        String cleanName = StringUtils.normalizeSpace(name);
        if (StringUtils.isEmpty(cleanName)) {
            throw new IllegalArgumentException("Podaj nazwę jednostki");
        }
        checkWord(cleanName, "Nazwa jednostki");
        String cleanPlural = StringUtils.normalizeSpace(plural);
        if (StringUtils.isEmpty(cleanPlural)) {
            cleanPlural = cleanName;
        }
        checkWord(cleanPlural, "Liczba mnoga");
        // forms are kept as written (lowercase, with Polish letters); the parser folds them when it compares, so two
        // forms that fold the same are one, and a form that folds to the name or plural is not needed
        Map<String, String> cleanForms = new LinkedHashMap<>();
        if (forms != null) {
            for (String form : forms) {
                String text = StringUtils.normalizeSpace(form);
                if (StringUtils.isEmpty(text)) {
                    continue;
                }
                checkWord(text, "Odmiana");
                cleanForms.putIfAbsent(PolishWords.fold(text), text.toLowerCase(Locale.ROOT));
            }
        }
        cleanForms.remove(PolishWords.fold(cleanName));
        cleanForms.remove(PolishWords.fold(cleanPlural));
        return new FoodUnit(cleanName, cleanPlural, new LinkedHashSet<>(cleanForms.values()));
    }

    private static void checkWord(String text, String what) {
        if (text.contains(" ")) {
            throw new IllegalArgumentException(what + " musi być jednym słowem: " + text);
        }
        if (text.length() > MAX_LENGTH) {
            throw new IllegalArgumentException(what + " jest za długa: " + text);
        }
        if (!text.chars()
                 .allMatch(Character::isLetter)) {
            throw new IllegalArgumentException(what + " może zawierać tylko litery: " + text);
        }
    }

    /** A form of the unit (name, plural, spoken form) must not be a form of another unit. */
    private static void checkNoClash(FoodUnit unit, String ignoredUnit) {
        // folded (as the parser compares) → as written, for the message
        Map<String, String> mine = new LinkedHashMap<>();
        mine.put(PolishWords.fold(unit.getName()), unit.getName());
        mine.putIfAbsent(PolishWords.fold(unit.getPlural()), unit.getPlural());
        unit.getForms()
            .forEach(form -> mine.putIfAbsent(PolishWords.fold(form), form));
        for (FoodUnit other : UnitParser.getUnits()) {
            if (other.getName()
                     .equals(ignoredUnit) || other.getName()
                                                  .equals(unit.getName())) {
                continue;
            }
            Set<String> theirs = new LinkedHashSet<>();
            theirs.add(PolishWords.fold(other.getName()));
            theirs.add(PolishWords.fold(other.getPlural()));
            other.getForms()
                 .forEach(form -> theirs.add(PolishWords.fold(form)));
            for (Map.Entry<String, String> form : mine.entrySet()) {
                if (theirs.contains(form.getKey())) {
                    throw new IllegalArgumentException(
                            "Słowo „" + form.getValue() + "” należy już do jednostki „" + other.getName() + "”");
                }
            }
        }
    }

    private void refresh(boolean foodsChanged) {
        try {
            cache.refresh();
            if (foodsChanged) {
                foodCache.refresh();
            }
        } catch (RuntimeException e) {
            log.error("Cache refresh after a unit change failed", e);
        }
    }
}
