package pl.diabetes.calculator.bolus;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.cache.MealCache;
import pl.diabetes.calculator.config.MealBolusReminderProperties;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The list "meals since the last manual bolus" of the replies and the reminder. Information only (AD-20): the dose is
 * the balance ({@link InsulinBalance}) and never depends on this list.
 */
@Component
public class MealsSinceBolus {

    /** A bolus up to this long before a food still counts as before it: the pump clock can be a minute off (AD-18). */
    static final Duration CLOCK_TOLERANCE = Duration.ofMinutes(2);
    /** Older foods are not listed. */
    static final Duration LOOKBACK = Duration.ofHours(2);

    private final MealBolusReminderProperties properties;
    private final Clock clock;

    @Autowired
    public MealsSinceBolus(MealBolusReminderProperties properties) {
        this(properties, Clock.systemUTC());
    }

    public MealsSinceBolus(MealBolusReminderProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * @param lastManualBolus the newest manual bolus, null when none or unknown (then every recent food is listed)
     * @param justAdded       the request's foods: always listed
     */
    public List<SingleFoodQueryResult> list(Instant lastManualBolus, Collection<SingleFoodQueryResult> justAdded) {
        Set<UUID> keep = justAdded.stream()
                                  .map(SingleFoodQueryResult::getId)
                                  .collect(Collectors.toSet());
        Instant oldest = clock.instant()
                              .minus(LOOKBACK);
        Instant after = lastManualBolus == null ? oldest : lastManualBolus.plus(CLOCK_TOLERANCE);
        List<SingleFoodQueryResult> foods = new ArrayList<>(MealCache.getRecentFoods()).stream()
                .filter(food -> keep.contains(food.getId())
                        || (food.getAddedAt().isAfter(oldest) && food.getAddedAt().isAfter(after) && !isIgnored(food)))
                .collect(Collectors.toCollection(ArrayList::new));
        justAdded.stream()
                 .filter(food -> foods.stream()
                                      .noneMatch(f -> f.getId()
                                                       .equals(food.getId())))
                 .forEach(foods::add);
        return foods;
    }

    /** Foods that need no bolus (glucose tablets): no reminder, not listed. */
    public boolean isIgnored(SingleFoodQueryResult food) {
        String name = food.getItem() == null ? null : food.getItem()
                                                          .getName();
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        return properties.getIgnoredFoodNames()
                         .stream()
                         .anyMatch(ignored -> !ignored.isBlank() && lower.contains(ignored.toLowerCase(Locale.ROOT)));
    }

    /** Below this dose (IU) there is nothing worth showing as "to give". */
    public double minDose() {
        return properties.getMinDose();
    }
}
