package com.icc.common.cache;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * One value that is slow to fetch (the counts of ServiceNow) and is asked for often (the dashboard).
 * <ul>
 *   <li>Young answer: returned as it is.</li>
 *   <li>Old answer: still returned at once, and a new one is fetched in the background for the next request.</li>
 *   <li>No answer yet, forgotten, or far too old: the caller waits for a new one, and sees the error if it cannot be fetched.</li>
 * </ul>
 */
public class RememberedValue<T> {

    private static final Logger log = LoggerFactory.getLogger(RememberedValue.class);

    private record Entry<T>(T value, long at) {
    }

    private final String name;
    private final Supplier<T> source;
    private final long freshMs;
    private final long tooOldMs;
    private final Executor executor;
    private final LongSupplier clock;
    private final AtomicBoolean refreshing = new AtomicBoolean();
    private volatile Entry<T> entry;
    private int version; // raised by forget(): an answer asked for before that is no longer kept

    public RememberedValue(String name, Supplier<T> source, Duration fresh, Duration tooOld) {
        this(name, source, fresh, tooOld, Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "refresh-" + name);
            thread.setDaemon(true);
            return thread;
        }), System::currentTimeMillis);
    }

    /** For the tests: the executor and the clock are given. */
    RememberedValue(String name, Supplier<T> source, Duration fresh, Duration tooOld, Executor executor, LongSupplier clock) {
        this.name = name;
        this.source = source;
        this.freshMs = fresh.toMillis();
        this.tooOldMs = tooOld.toMillis();
        this.executor = executor;
        this.clock = clock;
    }

    public T get() {
        Entry<T> known = entry;
        if (known == null || clock.getAsLong() - known.at() > tooOldMs) {
            return fetch();
        }
        if (clock.getAsLong() - known.at() > freshMs) {
            refreshInBackground();
        }
        return known.value();
    }

    /** The value is known to be wrong (this application just changed something): the next get() waits for a new one. */
    public synchronized void forget() {
        version++;
        entry = null;
    }

    public void refreshInBackground() {
        if (!refreshing.compareAndSet(false, true)) {
            return; // one refresh at a time
        }
        executor.execute(() -> {
            try {
                fetch();
            } catch (RuntimeException e) {
                log.warn("{} could not be refreshed: {}", name, e.getMessage());
            } finally {
                refreshing.set(false);
            }
        });
    }

    private T fetch() {
        int asked = currentVersion();
        T value = source.get();
        keep(value, asked);
        return value;
    }

    private synchronized int currentVersion() {
        return version;
    }

    private synchronized void keep(T value, int asked) {
        if (asked == version) {
            entry = new Entry<>(value, clock.getAsLong());
        }
    }
}
