package pl.diabetes.calculator.bolus;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MealChangeSignalTest {

    private final MealChangeSignal signal = new MealChangeSignal();

    @Test
    void unknownVersionAnswersAtOnce() throws Exception {
        assertNotEquals(5L, signal.awaitChange(5L, 10_000));
    }

    @Test
    void unchangedVersionWaitsThenReturnsTheSame() throws Exception {
        long known = signal.version();
        long start = System.currentTimeMillis();
        assertEquals(known, signal.awaitChange(known, 200));
        assertTrue(System.currentTimeMillis() - start >= 190);
    }

    @Test
    void bumpWakesTheWaiter() throws Exception {
        long known = signal.version();
        CompletableFuture<Long> waiter = CompletableFuture.supplyAsync(() -> {
            try {
                return signal.awaitChange(known, 10_000);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
        Thread.sleep(100);
        signal.bump();
        assertEquals(known + 1, waiter.get());
    }
}
