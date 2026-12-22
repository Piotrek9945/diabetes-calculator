package pl.diabetes.calculator.bolus;

import org.springframework.stereotype.Component;

/**
 * A counter that grows whenever a meal row changes (added, edited, removed), whoever did it: the apps, the watch, Home
 * Assistant. {@code GET /bolus/changes} long-polls it, so the patched AndroidAPS refreshes the dose at once instead of
 * waiting for its next glucose reading. In memory: after a restart the number differs from the client's, which then
 * simply refreshes once.
 */
@Component
public class MealChangeSignal {

    private final Object lock = new Object();
    private long version = System.currentTimeMillis();

    public void bump() {
        synchronized (lock) {
            version++;
            lock.notifyAll();
        }
    }

    public long version() {
        synchronized (lock) {
            return version;
        }
    }

    /** Returns the current version, as soon as it differs from {@code known} or after {@code maxMillis}. */
    public long awaitChange(long known, long maxMillis) throws InterruptedException {
        long deadline = System.currentTimeMillis() + maxMillis;
        synchronized (lock) {
            while (version == known) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) break;
                lock.wait(left);
            }
            return version;
        }
    }
}
