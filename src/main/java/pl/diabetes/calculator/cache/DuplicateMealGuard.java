package pl.diabetes.calculator.cache;

import org.springframework.stereotype.Component;
import pl.diabetes.calculator.model.CountModifier;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Rejects a meal submission whose result is identical to the previous successful one, when it comes less than
 * {@link #WINDOW} after it. Protects against the same meal being added twice (e.g. a repeated voice command).
 */
@Component
public class DuplicateMealGuard {

    public static final Duration WINDOW = Duration.ofMinutes(1);

    private final Clock clock;
    private Map<Entry, Long> lastSignature;
    private Instant lastTime;

    public DuplicateMealGuard() {
        this(Clock.systemUTC());
    }

    DuplicateMealGuard(Clock clock) {
        this.clock = clock;
    }

    // Order of foods does not matter: "A i B" equals "B i A".
    private static Map<Entry, Long> signatureOf(List<SingleFoodQueryResult> results) {
        return results.stream()
                      .map(result -> new Entry(result.getItem(), result.getCount(), result.getCountModifier()))
                      .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
    }

    /**
     * Atomically checks the results against the previous successful submission and, if they are not a duplicate,
     * remembers them as the new previous submission.
     *
     * @return {@code true} when the results may be added, {@code false} when they duplicate the previous submission
     */
    public synchronized boolean tryRegister(List<SingleFoodQueryResult> results) {
        Map<Entry, Long> signature = signatureOf(results);
        Instant now = clock.instant();
        if (lastTime != null && signature.equals(lastSignature) && now.isBefore(lastTime.plus(WINDOW))) {
            return false;
        }
        lastSignature = signature;
        lastTime = now;
        return true;
    }

    /**
     * Forgets the previous submission, so the same meal can be added again right away.
     */
    public synchronized void reset() {
        lastSignature = null;
        lastTime = null;
    }

    private record Entry(FoodItem item, Double count, CountModifier countModifier) {
    }
}
