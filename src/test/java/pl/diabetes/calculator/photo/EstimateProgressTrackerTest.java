package pl.diabetes.calculator.photo;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class EstimateProgressTrackerTest {

    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-03T12:00:00Z"));
    private final EstimateProgressTracker tracker = new EstimateProgressTracker(new Clock() {
        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    });

    @Test
    void reportsWhichModelsAreStillAwaited() {
        assertThat(tracker.start("req-1", List.of("claude-opus-5-5", "gemini-3.6-flash", "gemini-3.5-flash-lite"))).isTrue();
        assertThat(tracker.get("req-1")).contains(
                new EstimateProgress(3, 0, List.of("claude-opus-5-5", "gemini-3.6-flash", "gemini-3.5-flash-lite"), false));

        tracker.answered("req-1", 1);
        tracker.answered("req-1", 2);
        assertThat(tracker.get("req-1")).contains(new EstimateProgress(3, 2, List.of("claude-opus-5-5"), false));

        tracker.finish("req-1");
        assertThat(tracker.get("req-1")).contains(new EstimateProgress(3, 2, List.of(), true));
    }

    @Test
    void secondStageModelsAreAddedToTheTotal() {
        tracker.start("req-1", List.of("gemini-3.6-flash", "gemini-3.5-flash-lite"));
        tracker.answered("req-1", 0);
        tracker.answered("req-1", 1);

        tracker.extend("req-1", List.of("claude-sonnet-5-5", "gemini-3.7-flash"));
        tracker.answered("req-1", 3);
        assertThat(tracker.get("req-1")).contains(new EstimateProgress(4, 3, List.of("claude-sonnet-5-5"), false));
        tracker.extend("unknown", List.of("m")); // ignored
    }

    @Test
    void unknownInvalidAndOldIdsHaveNoProgress() {
        assertThat(tracker.get("nope")).isEmpty();
        assertThat(tracker.get(null)).isEmpty();
        assertThat(tracker.start("bad id!", List.of("m"))).isFalse();
        assertThat(tracker.start("x".repeat(65), List.of("m"))).isFalse();

        tracker.start("req-1", List.of("m"));
        now.set(now.get().plus(EstimateProgressTracker.KEEP).plusSeconds(1));
        assertThat(tracker.get("req-1")).isEmpty();
    }

    @Test
    void tracksAtMostMaxEntries() {
        for (int i = 0; i < EstimateProgressTracker.MAX_ENTRIES; i++) {
            assertThat(tracker.start("req-" + i, List.of("m"))).isTrue();
        }
        assertThat(tracker.start("one-more", List.of("m"))).isFalse();

        now.set(now.get().plus(EstimateProgressTracker.KEEP).plusSeconds(1)); // old entries are dropped on start
        assertThat(tracker.start("one-more", List.of("m"))).isTrue();
    }
}
