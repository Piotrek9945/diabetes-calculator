package pl.diabetes.calculator.photo;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

/**
 * Progress of running photo estimates, keyed by a request id the client chooses (e.g. a UUID). Kept in memory only:
 * entries are dropped {@link #KEEP} after they started, and at most {@link #MAX_ENTRIES} are tracked.
 */
class EstimateProgressTracker {

    static final Duration KEEP = Duration.ofMinutes(10);
    static final int MAX_ENTRIES = 100;
    private static final Pattern VALID_ID = Pattern.compile("[A-Za-z0-9-]{1,64}");

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private final Clock clock;

    EstimateProgressTracker() {
        this(Clock.systemUTC());
    }

    EstimateProgressTracker(Clock clock) {
        this.clock = clock;
    }

    static boolean isValidId(String requestId) {
        return requestId != null && VALID_ID.matcher(requestId).matches();
    }

    /** @return false when the id is invalid or too many estimates are tracked (the estimate still runs) */
    boolean start(String requestId, List<String> models) {
        if (!isValidId(requestId)) {
            return false;
        }
        Instant now = clock.instant();
        entries.values().removeIf(entry -> entry.started.isBefore(now.minus(KEEP)));
        if (entries.size() >= MAX_ENTRIES && !entries.containsKey(requestId)) {
            return false;
        }
        entries.put(requestId, new Entry(new CopyOnWriteArrayList<>(models), now));
        return true;
    }

    /** More models were asked (second stage); they get the next positions after the ones already tracked. */
    void extend(String requestId, List<String> models) {
        Entry entry = entries.get(requestId);
        if (entry != null) {
            entry.models.addAll(models);
        }
    }

    /** The model at this position of the started list answered or failed. */
    void answered(String requestId, int index) {
        Entry entry = entries.get(requestId);
        if (entry != null) {
            entry.answered.add(index);
        }
    }

    void finish(String requestId) {
        Entry entry = entries.get(requestId);
        if (entry != null) {
            entry.done = true;
        }
    }

    Optional<EstimateProgress> get(String requestId) {
        Entry entry = requestId == null ? null : entries.get(requestId);
        if (entry == null || entry.started.isBefore(clock.instant().minus(KEEP))) {
            return Optional.empty();
        }
        List<String> models = List.copyOf(entry.models);
        List<String> waiting = IntStream.range(0, models.size())
                                        .filter(i -> !entry.answered.contains(i))
                                        .mapToObj(models::get)
                                        .toList();
        return Optional.of(new EstimateProgress(models.size(), models.size() - waiting.size(),
                                                entry.done ? List.of() : waiting, entry.done));
    }

    private static final class Entry {
        final List<String> models;
        final Instant started;
        final Set<Integer> answered = ConcurrentHashMap.newKeySet();
        volatile boolean done;

        Entry(List<String> models, Instant started) {
            this.models = models;
            this.started = started;
        }
    }
}
