package io.github.retronym.sharedjavac;

import com.sun.management.ThreadMXBean;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLongArray;
import javax.tools.StandardJavaFileManager;

/** What javac costs, for measurements: set the system property {@code sharedjavac.stats}. */
public final class Timings {
    static final boolean ENABLED = Boolean.getBoolean("sharedjavac.stats");
    private static final AtomicInteger COMPILATIONS = new AtomicInteger();

    /** Wall time, CPU time, CPU time in user mode, all in ns, and bytes allocated. */
    private static final AtomicLongArray TOTAL = new AtomicLongArray(4);

    private Timings() {}

    private static long[] now() {
        ThreadMXBean thread = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        return new long[] {
            System.nanoTime(),
            thread.getCurrentThreadCpuTime(),
            thread.getCurrentThreadUserTime(),
            thread.getCurrentThreadAllocatedBytes()
        };
    }

    /** Adds what the current thread uses until this is closed. */
    static final class Span implements AutoCloseable {
        private final long[] start = now();

        @Override
        public void close() {
            long[] end = now();
            for (int i = 0; i < end.length; i++) TOTAL.addAndGet(i, end[i] - start[i]);
        }
    }

    /** Null, which try-with-resources skips, unless measuring. */
    static Span span() {
        return ENABLED ? new Span() : null;
    }

    static void countCompilation() {
        COMPILATIONS.incrementAndGet();
    }

    /** javac's own file manager, with the time to close it counted: that is when it closes its JARs. */
    static final class TimedFileManager extends ForwardingStandardFileManager {
        TimedFileManager(StandardJavaFileManager delegate) {
            super(delegate);
        }

        StandardJavaFileManager delegate() {
            return fileManager;
        }

        @Override
        public void close() throws IOException {
            try (Span span = span()) {
                super.close();
            }
        }
    }

    /** What was recorded since the last call, summed over threads. */
    public static String take() {
        return COMPILATIONS.getAndSet(0) + " compilations, " + TOTAL.getAndSet(0, 0) / 1_000_000 + " ms in javac, "
                + TOTAL.getAndSet(1, 0) / 1_000_000 + " ms CPU, " + TOTAL.getAndSet(2, 0) / 1_000_000 + " ms user, "
                + (TOTAL.getAndSet(3, 0) >> 20) + " MB allocated";
    }
}
