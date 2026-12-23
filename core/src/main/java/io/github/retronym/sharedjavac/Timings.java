package io.github.retronym.sharedjavac;

import java.util.concurrent.atomic.AtomicLong;

/** The time spent in javac, for measurements: set the system property {@code sharedjavac.stats}. */
public final class Timings {
    static final boolean ENABLED = Boolean.getBoolean("sharedjavac.stats");
    private static final AtomicLong NANOS = new AtomicLong();
    private static final AtomicLong COMPILATIONS = new AtomicLong();

    private Timings() {}

    static void add(long nanos) {
        NANOS.addAndGet(nanos);
        COMPILATIONS.incrementAndGet();
    }

    /** What was recorded since the last call, summed over threads. */
    public static String take() {
        return COMPILATIONS.getAndSet(0) + " compilations, " + NANOS.getAndSet(0) / 1_000_000 + " ms in javac";
    }
}
