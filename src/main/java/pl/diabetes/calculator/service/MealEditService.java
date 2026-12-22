package pl.diabetes.calculator.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import pl.diabetes.calculator.cache.DuplicateMealGuard;
import pl.diabetes.calculator.cache.LastSubmissionCache;
import pl.diabetes.calculator.cache.MealCache;
import pl.diabetes.calculator.client.NightscoutReadClient;
import pl.diabetes.calculator.client.NightscoutWriteClient;
import pl.diabetes.calculator.equivalent.calculator.ExtendedCarbsPlanner;
import pl.diabetes.calculator.equivalent.calculator.model.ExtendedCarbsPlan;
import pl.diabetes.calculator.equivalent.calculator.model.ProteinFatEquivalent;
import pl.diabetes.calculator.helpers.Emoji;
import pl.diabetes.calculator.helpers.MessageResponseUtil;
import pl.diabetes.calculator.helpers.NumberUtil;
import pl.diabetes.calculator.model.CountModifier;
import pl.diabetes.calculator.model.FoodQueryResult;
import pl.diabetes.calculator.model.entity.MealHistory;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;
import pl.diabetes.calculator.model.nightscout.response.Treatment;
import pl.diabetes.calculator.repository.MealHistoryRepository;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Foods added by the calculator in the last 24 h ("Wyświetl podany posiłek"): delete one, or set the percent of the
 * added portion that was eaten ("Przyjęte"). A change goes everywhere the food is: its history row, its WW treatment
 * in Nightscout (replaced: the new one is added, then the old one soft-deleted, which AAPS follows like an undo), the
 * open meal in memory (so the meal timer sends the right WBT) and, when the meal timer has already sent it, the meal's
 * shared WBT treatment (recalculated from the meal's rows).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MealEditService {

    public static final int MIN_PERCENT = 1;
    public static final int MAX_PERCENT = 300;
    public static final int MIN_TIMES = 1;
    public static final int MAX_TIMES = 20;
    static final Duration RECENT = Duration.ofHours(24);
    /**
     * Rows saved before the WW identifier was stored: their date was the meal timer's time, up to 30 min after the WW
     * treatment, so the treatment is looked for in this window before the row's date.
     */
    static final Duration LEGACY_MATCH_BEFORE = Duration.ofMinutes(40);
    static final Duration LEGACY_MATCH_AFTER = Duration.ofMinutes(2);
    private static final String MEAL_BOLUS = "Meal Bolus";

    private final MealHistoryRepository mealHistoryRepository;
    private final NightscoutWriteClient nightscoutWriteClient;
    private final NightscoutReadClient nightscoutReadClient;
    private final ExtendedCarbsPlanner extendedCarbsPlanner;
    private final MealSubmitScheduler mealSubmitScheduler;
    private final LastSubmissionCache lastSubmissionCache;
    private final MealService mealService;
    private final DuplicateMealGuard duplicateMealGuard;

    public record RecentMeal(UUID id, LocalDateTime date, String description, Double count, Integer carbsInGrams,
                             Integer fatProteinCarbsInGrams, Integer energyInKcal, int consumedPercent) {
    }

    /** @param meal the changed food, null after a delete */
    public record EditResult(RecentMeal meal, List<String> warnings) {
    }

    private record CarbTreatment(String identifier, Instant at) {
    }

    public List<RecentMeal> getRecent() {
        Instant from = Instant.now()
                              .minus(RECENT);
        // One hour more on the local column: it is an hour short when the clocks went back in between.
        return mealHistoryRepository.findAllByDateAfterOrderByDateDesc(
                                            LocalDateTime.ofInstant(from.minus(Duration.ofHours(1)), ZoneId.systemDefault()))
                                    .stream()
                                    .filter(row -> row.instant() != null && row.instant().isAfter(from))
                                    .sorted(Comparator.comparing(MealHistory::instant).reversed())
                                    .map(MealEditService::toRecentMeal)
                                    .toList();
    }

    /**
     * Sets the eaten part of the food to {@code percent} of the portion as it was added (not of the current one).
     * Lowering it changes this food (history, Nightscout, the open meal). Raising it never changes it: a new meal is
     * added now with the difference ({@code 50% -> 100%} adds a meal of 50%), like any added meal.
     *
     * @throws IllegalArgumentException when the percent is out of range
     * @throws NoSuchElementException   when there is no such food
     * @throws IllegalStateException    when Nightscout rejects the change (nothing is changed then)
     */
    public EditResult setConsumedPercent(UUID id, int percent) {
        if (percent < MIN_PERCENT || percent > MAX_PERCENT) {
            throw new IllegalArgumentException("Procent musi być od " + MIN_PERCENT + " do " + MAX_PERCENT);
        }
        MealHistory current = find(id);
        int currentPercent = current.getConsumedPercentOrFull();
        if (percent == currentPercent) {
            return new EditResult(toRecentMeal(current), new ArrayList<>());
        }
        if (percent > currentPercent) {
            return addCopies(current, 1, percent - currentPercent).result();
        }
        synchronized (MealCache.class) {
            MealHistory row = find(id);
            List<String> warnings = new ArrayList<>();
            if (row.getOriginalCount() == null && row.getOriginalCarbsInGrams() == null) {
                row.setOriginalCount(row.getCount());
                row.setOriginalCarbsInGrams(row.getCalculatedCarbsInGrams());
                row.setOriginalFatProteinCarbsInGrams(row.getCalculatedFatProteinCarbsInGrams());
            }
            double factor = percent / 100.0;
            Double count = row.getOriginalCount() == null ? null
                    : NumberUtil.roundToTwoDecimalPlaces(row.getOriginalCount() * factor);
            Integer carbs = scale(row.getOriginalCarbsInGrams(), factor);
            Integer fatProteinCarbs = scale(row.getOriginalFatProteinCarbsInGrams(), factor);

            Optional<SingleFoodQueryResult> open = MealCache.findFood(id);
            SingleFoodQueryResult scaled = null;
            if (open.isPresent() && count != null) {
                // Same rounding as when the food was added, so the open meal, the row and Nightscout agree.
                scaled = open.get()
                             .withCount(count);
                carbs = scaled.getCarbEquivalent()
                              .getRoundedToIntGrams();
                fatProteinCarbs = scaled.getProteinFatEquivalent()
                                        .getRoundedToIntGrams();
            }

            Optional<CarbTreatment> treatment = findCarbTreatment(row);
            if (treatment.isPresent()) {
                int newCarbs = carbs == null ? 0 : carbs;
                String note = SingleFoodQueryResult.getNightscoutFoodCompositionNote(count, row.getCountModifierOrNormal(),
                                                                               row.getFoodItem(), false);
                Instant newAt = treatment.get()
                                         .at()
                                         .plusMillis(1);
                String newId = replaceTreatment(treatment.get()
                                                         .identifier(),
                                                () -> nightscoutWriteClient.addCarb(newCarbs, 0, note, newAt));
                row.setNightscoutCarbId(newId);
                row.setNightscoutCarbAt(newAt);
            } else {
                warnings.add("Nie znaleziono wpisu tego posiłku w Nightscout, zmieniono tylko historię posiłków");
            }

            row.setCount(count);
            row.setCalculatedCarbsInGrams(carbs);
            row.setCalculatedFatProteinCarbsInGrams(fatProteinCarbs);
            row.setConsumedPercent(percent);
            mealHistoryRepository.save(row);

            if (scaled != null) {
                scaled.setNightscoutCarbId(row.getNightscoutCarbId());
                scaled.setNightscoutCarbAt(row.getNightscoutCarbAt());
                MealCache.replaceFood(scaled);
                lastSubmissionCache.replace(scaled);
            }
            recalculateExtendedCarbs(row.getExtendedCarbsAt(), row.getNightscoutExtendedCarbsId(), warnings);
            return new EditResult(toRecentMeal(row), warnings);
        }
    }

    /**
     * Adds {@code times} new meals like the food, each of {@code percent} of the portion as it was added, now. They are
     * added like any meal (history, Nightscout, meal timer, dose, reminders), all in one submission.
     *
     * @throws IllegalArgumentException when the food cannot be repeated or the portion is too small
     * @throws NoSuchElementException   when there is no such food
     */
    public EditResult repeat(UUID id, int times) {
        if (times < MIN_TIMES || times > MAX_TIMES) {
            throw new IllegalArgumentException("Liczba powtórzeń musi być od " + MIN_TIMES + " do " + MAX_TIMES);
        }
        MealHistory source = find(id);
        return addCopies(source, times, source.getConsumedPercentOrFull()).result();
    }

    /**
     * Voice command "Powtórz posiłek": adds the last submission again when it was exactly one food (same portion and
     * percent as it is now, through {@link #repeat}). Nothing is changed and a Polish message is returned instead when
     * there is no last submission (none yet, undone, deleted, or lost by a restart) or it had several foods.
     *
     * @return the usual reply of an added meal (the dose now), or the reason nothing was added
     */
    public String repeatLast() {
        List<SingleFoodQueryResult> last = lastSubmissionCache.getLast();
        if (last.isEmpty()) {
            return Emoji.ERROR.getUnicode() + " Nie ma ostatniego posiłku do powtórzenia";
        }
        if (last.size() > 1) {
            return Emoji.ERROR.getUnicode() + " Ostatni posiłek składał się z kilku pozycji, nie dodaję posiłku";
        }
        try {
            MealHistory source = find(last.get(0)
                                          .getId());
            return addCopies(source, 1, source.getConsumedPercentOrFull()).reply();
        } catch (NoSuchElementException | IllegalArgumentException e) {
            return Emoji.ERROR.getUnicode() + " " + e.getMessage();
        }
    }

    private record Added(EditResult result, String reply) {
    }

    private Added addCopies(MealHistory source, int times, int percent) {
        if (source.getFoodItem() == null || source.getCount() == null) {
            throw new IllegalArgumentException("Tego posiłku nie można powtórzyć");
        }
        double base = source.getOriginalCount() != null ? source.getOriginalCount() : source.getCount();
        double count = NumberUtil.roundToTwoDecimalPlaces(base * percent / 100.0);
        if (count <= 0) {
            throw new IllegalArgumentException("Porcja jest za mała");
        }
        CountModifier modifier = source.getCountModifierOrNormal();
        List<SingleFoodQueryResult> copies = new ArrayList<>();
        for (int i = 0; i < times; i++) {
            copies.add(new SingleFoodQueryResult(new FoodQueryResult(modifier, count, source.getFoodItem(), false)));
        }
        duplicateMealGuard.reset(); // asked for on purpose, so not "the same meal twice by mistake"
        String reply = mealService.submitMeals(copies);
        if (percent != 100) {
            // The copies look like the source ("Przyjęte 40 %") and later changes are percents of the same portion.
            Integer originalCarbs = source.getOriginalCarbsInGrams() != null ? source.getOriginalCarbsInGrams()
                    : source.getOriginalCount() == null ? source.getCalculatedCarbsInGrams() : null;
            Integer originalFatProtein = source.getOriginalFatProteinCarbsInGrams() != null
                    ? source.getOriginalFatProteinCarbsInGrams()
                    : source.getOriginalCount() == null ? source.getCalculatedFatProteinCarbsInGrams() : null;
            for (SingleFoodQueryResult copy : copies) {
                mealHistoryRepository.findById(copy.getId())
                                     .ifPresent(row -> {
                                         row.setOriginalCount(base);
                                         row.setOriginalCarbsInGrams(originalCarbs);
                                         row.setOriginalFatProteinCarbsInGrams(originalFatProtein);
                                         row.setConsumedPercent(percent);
                                         mealHistoryRepository.save(row);
                                     });
            }
        }
        return new Added(new EditResult(toRecentMeal(source), new ArrayList<>()), reply);
    }

    /**
     * Deletes the food: soft-deletes its WW treatment, takes it out of the open meal and recalculates the meal's WBT.
     * When Nightscout rejects the delete, the food stays (as with undo), so it can be tried again.
     *
     * @throws NoSuchElementException when there is no such food
     * @throws IllegalStateException  when Nightscout rejects the delete
     */
    public EditResult delete(UUID id) {
        synchronized (MealCache.class) {
            MealHistory row = find(id);
            List<String> warnings = new ArrayList<>();
            Optional<CarbTreatment> treatment = findCarbTreatment(row);
            if (treatment.isPresent()) {
                nightscoutWriteClient.deleteTreatment(treatment.get()
                                                               .identifier());
            } else {
                warnings.add("Nie znaleziono wpisu tego posiłku w Nightscout, usunięto tylko z historii posiłków");
            }
            boolean wasOpen = MealCache.containsFood(id);
            MealCache.removeFoodById(id);
            lastSubmissionCache.forget(id);
            if (wasOpen && MealCache.getMealFoods()
                                    .isEmpty()) {
                mealSubmitScheduler.cancelScheduler();
            }
            mealHistoryRepository.delete(row);
            mealHistoryRepository.flush();
            recalculateExtendedCarbs(row.getExtendedCarbsAt(), row.getNightscoutExtendedCarbsId(), warnings);
            return new EditResult(null, warnings);
        }
    }

    private MealHistory find(UUID id) {
        return mealHistoryRepository.findById(id)
                                    .orElseThrow(() -> new NoSuchElementException("Nie ma takiego posiłku"));
    }

    private static Integer scale(Integer grams, double factor) {
        return grams == null ? null : NumberUtil.roundToInt(grams * factor);
    }

    /**
     * Adds the new treatment, then soft-deletes the old one. When the old one cannot be deleted, the new one is
     * deleted again, so AAPS never counts both. The new one must have another date than the old one: Nightscout API v3
     * derives the identifier from device, date and event type, so the same date would overwrite the old treatment and
     * return its identifier (then it is kept, not deleted).
     *
     * @return the new treatment's identifier
     * @throws IllegalStateException when Nightscout rejects either step
     */
    private String replaceTreatment(String oldId, java.util.function.Supplier<String> add) {
        String newId = add.get();
        if (newId == null) {
            throw new IllegalStateException("Nie udało się zapisać zmiany w Nightscout");
        }
        if (newId.equals(oldId)) {
            log.warn("Nightscout overwrote treatment {} instead of adding a new one; keeping it", oldId);
            return newId;
        }
        try {
            nightscoutWriteClient.deleteTreatment(oldId);
        } catch (RuntimeException e) {
            try {
                nightscoutWriteClient.deleteTreatment(newId);
            } catch (RuntimeException rollback) {
                log.error("Treatment {} replaced {}, but neither could be deleted; both are in Nightscout", newId,
                          oldId, rollback);
            }
            throw e;
        }
        return newId;
    }

    /**
     * The food's WW treatment: by the stored identifier, or for older rows the calculator's carb treatment with the same
     * grams and the food's name close before the row's date.
     */
    private Optional<CarbTreatment> findCarbTreatment(MealHistory row) {
        Instant date = row.instant()
                          .truncatedTo(ChronoUnit.MILLIS);
        if (row.getNightscoutCarbId() != null) {
            return Optional.of(new CarbTreatment(row.getNightscoutCarbId(), row.getNightscoutCarbAt() != null
                    ? row.getNightscoutCarbAt() : date));
        }
        if (row.getCalculatedCarbsInGrams() == null || row.getFoodItem() == null
            || row.getFoodItem()
                  .getName() == null) {
            return Optional.empty();
        }
        try {
            return nightscoutReadClient.getTreatments(date.minus(LEGACY_MATCH_BEFORE), date.plus(LEGACY_MATCH_AFTER))
                                       .stream()
                                       .filter(t -> t.valid() && MEAL_BOLUS.equals(t.getEventType())
                                                    && t.getIdentifier() != null && t.getDate() != null
                                                    && t.getCarbs() != null && t.durationMillis() == 0
                                                    && NumberUtil.roundToInt(t.getCarbs())
                                                       == row.getCalculatedCarbsInGrams()
                                                    && t.getNotes() != null && t.getNotes()
                                                                                .contains(row.getFoodItem()
                                                                                             .getName()))
                                       .min(Comparator.comparingLong(t -> Math.abs(t.getDate() - date.toEpochMilli())))
                                       .map(t -> new CarbTreatment(t.getIdentifier(), Instant.ofEpochMilli(t.getDate())));
        } catch (RuntimeException e) {
            log.warn("Could not look for the carb treatment of meal history row {}", row.getId(), e);
            return Optional.empty();
        }
    }

    /**
     * Replaces the meal's WBT treatment with one calculated from the meal's remaining rows (same start), or only deletes
     * it when the meal is now below the WBT threshold. Failures are warnings: the food itself is already changed.
     */
    private void recalculateExtendedCarbs(Instant at, String oldId, List<String> warnings) {
        if (at == null || oldId == null) {
            return;
        }
        List<MealHistory> rows = mealHistoryRepository.findAllByExtendedCarbsAt(at)
                                                      .stream()
                                                      .sorted(Comparator.comparing(MealHistory::instant))
                                                      .toList();
        double fatProteinGrams = rows.stream()
                                     .map(MealHistory::getCalculatedFatProteinCarbsInGrams)
                                     .filter(java.util.Objects::nonNull)
                                     .mapToDouble(Integer::doubleValue)
                                     .sum();
        double carbs = rows.stream()
                           .map(MealHistory::getCalculatedCarbsInGrams)
                           .filter(java.util.Objects::nonNull)
                           .mapToDouble(Integer::doubleValue)
                           .sum();
        Optional<ExtendedCarbsPlan> plan = extendedCarbsPlanner.plan(new ProteinFatEquivalent(fatProteinGrams / 10),
                                                                     carbs);
        String newId = null;
        Instant newAt = at.plusMillis(1); // another identifier, see replaceTreatment
        try {
            if (plan.isPresent()) {
                String note = rows.stream()
                                  .map(row -> SingleFoodQueryResult.getNightscoutFoodCompositionNote(row.getCount(),
                                                                                                     row.getCountModifierOrNormal(),
                                                                                                     row.getFoodItem(),
                                                                                                     true))
                                  .collect(Collectors.joining(MessageResponseUtil.ENTER))
                              + MessageResponseUtil.ENTER + plan.get()
                                                                .noteLine();
                newId = replaceTreatment(oldId, () -> nightscoutWriteClient.addCarb(plan.get()
                                                                                        .grams(), plan.get()
                                                                                                      .durationMinutes(),
                                                                                    note, newAt));
            } else {
                nightscoutWriteClient.deleteTreatment(oldId);
            }
        } catch (RuntimeException e) {
            log.error("WBT treatment {} was not recalculated", oldId, e);
            warnings.add("Nie przeliczono WBT posiłku w Nightscout: " + e.getMessage());
            return;
        }
        String id = newId;
        Instant start = newId == null ? at : newAt;
        rows.forEach(row -> {
            row.setNightscoutExtendedCarbsId(id);
            row.setExtendedCarbsAt(start);
        });
        mealHistoryRepository.saveAll(rows);
    }

    /**
     * The row as the history shows it: the portion, WW and WBT as added (before the percent, the percent is its own
     * field), not the values the percent already changed.
     */
    static RecentMeal toRecentMeal(MealHistory row) {
        Double count = row.getOriginalCount() != null ? row.getOriginalCount() : row.getCount();
        Integer carbs = row.getOriginalCarbsInGrams() != null ? row.getOriginalCarbsInGrams()
                : row.getCalculatedCarbsInGrams();
        Integer fatProtein = row.getOriginalFatProteinCarbsInGrams() != null ? row.getOriginalFatProteinCarbsInGrams()
                : row.getCalculatedFatProteinCarbsInGrams();
        String description = row.getFoodItem() == null || row.getFoodItem()
                                                             .getName() == null ? "?"
                : SingleFoodQueryResult.getNightscoutFoodCompositionNote(count, row.getCountModifierOrNormal(),
                                                                               row.getFoodItem(), false);
        return new RecentMeal(row.getId(), row.getDate(), description, count, carbs, fatProtein,
                              energyInKcal(row, count), row.getConsumedPercentOrFull());
    }

    /**
     * Whole energy (kcal) of the portion as added: the food's energy per its portion times the count and the size
     * (small 0.8, big 1.2, as the carbs); null if unknown.
     */
    private static Integer energyInKcal(MealHistory row, Double count) {
        if (row.getFoodItem() == null || row.getFoodItem().getEnergy() == null || count == null
            || row.getFoodItem().getPortion() == null || row.getFoodItem().getPortion() == 0) {
            return null;
        }
        double size = SingleFoodQueryResult.getCountMultiplier(row.getCountModifierOrNormal());
        return NumberUtil.roundToInt(row.getFoodItem().getEnergy() * count * size / row.getFoodItem().getPortion());
    }
}
