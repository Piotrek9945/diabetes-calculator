package pl.diabetes.calculator.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.cache.MealCache;
import pl.diabetes.calculator.model.CountModifier;
import pl.diabetes.calculator.model.entity.MealHistory;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;
import pl.diabetes.calculator.repository.MealHistoryRepository;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;

/**
 * After a restart (a deploy) puts the foods of the last 3 hours back into {@link MealCache#getRecentFoods()}, so "the
 * meals since the last bolus" does not start empty and claim there are none. The open meal (the WBT timer) is not
 * restored.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class RecentMealsRestorer implements ApplicationRunner {

    static final Duration LOOKBACK = Duration.ofHours(3);

    private final MealHistoryRepository mealHistoryRepository;

    @Override
    public void run(ApplicationArguments args) {
        try {
            MealCache.restoreRecent(restore(Instant.now()));
        } catch (RuntimeException e) {
            log.warn("Recent meals were not restored from the history", e);
        }
    }

    List<SingleFoodQueryResult> restore(Instant now) {
        Instant from = now.minus(LOOKBACK);
        // The local column is an hour short of the instant when the clocks went back in between, hence the extra hour.
        List<MealHistory> rows = mealHistoryRepository.findAllByDateAfterOrderByDateDesc(
                LocalDateTime.ofInstant(from.minus(Duration.ofHours(1)), ZoneId.systemDefault()));
        List<SingleFoodQueryResult> foods = rows.stream()
                                                .filter(row -> row.getFoodItem() != null && row.getCount() != null)
                                                .filter(row -> row.instant() != null && row.instant().isAfter(from))
                                                .map(RecentMealsRestorer::toFood)
                                                .sorted(Comparator.comparing(SingleFoodQueryResult::getAddedAt))
                                                .toList();
        log.info("Restored {} recent meals from the history", foods.size());
        return foods;
    }

    private static SingleFoodQueryResult toFood(MealHistory row) {
        CountModifier modifier = CountModifier.NORMAL;
        if (row.getCountModifier() != null) {
            try {
                modifier = CountModifier.valueOf(row.getCountModifier());
            } catch (IllegalArgumentException e) {
                // an unknown name: treat as a normal portion
            }
        }
        Instant addedAt = row.instant();
        return SingleFoodQueryResult.restore(row.getId(), row.getFoodItem(), modifier, row.getCount(), addedAt,
                                             row.getNightscoutCarbId(), row.getNightscoutCarbAt());
    }
}
