package io.canvasmc.canvas.util;

import com.mojang.logging.LogUtils;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Splits pure work a tick thread does into slices that idle helper threads may take while the tick thread works
 * through them too. A helper is a plain thread, never a tick thread, so it owns no region and every ownership check
 * fails on it: a slice may read only what no thread writes while the slices run, and may write only the indexes it was
 * given. The tick thread never waits for a slice nobody has started, so with every core busy it runs them all itself.
 * Each slice taken wakes at most one more helper, so helpers join only as fast as they get to run; there is one helper
 * fewer than the processors, and work is split only when there is enough of it, so nothing here is configured.
 *
 * <p>A slice that throws makes {@link #run} return {@code false} once every slice has finished, with the throw logged
 * once per caller and run of the server: the caller then does the work the way it did before, which is safe because the slices
 * changed nothing but their own outputs.</p>
 */
public final class TickSlices {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int HELPERS = Math.max(0, Runtime.getRuntime().availableProcessors() - 1);
    private static final int OWNER_SPINS = 1 << 10;
    private static final ConcurrentLinkedQueue<Job> JOBS = new ConcurrentLinkedQueue<>();
    private static final ConcurrentLinkedQueue<Helper> IDLE = new ConcurrentLinkedQueue<>();
    private static final Set<Class<?>> LOGGED_FAILURES = ConcurrentHashMap.newKeySet();

    static {
        for (int i = 0; i < HELPERS; ++i) {
            new Helper(i).start();
        }
    }

    private TickSlices() {
    }

    /**
     * Runs {@code body} over {@code [0, size)} in slices of at least {@code grain} indexes, on the calling thread and
     * on any helper that is free, and returns once every slice has finished.
     *
     * @param size  the number of indexes
     * @param grain the fewest indexes worth handing to another thread
     * @param body  the work for one slice; it reads only state no thread writes until this returns and writes only
     *              outputs owned by its own indexes
     * @return {@code true} if every slice finished normally, {@code false} if one threw, in which case the outputs
     * must be discarded
     */
    public static boolean run(final int size, final int grain, final Slice body) {
        if (size <= 0) {
            return true;
        }

        final int slices = isHelper() ? 1 : (int) Math.min(HELPERS + 1L, Math.max(1L, size / (long) Math.max(1, grain)));
        final Job job = new Job(size, slices, body, Thread.currentThread());
        if (slices == 1) {
            job.runSlice(0);
            return job.finish();
        }

        JOBS.offer(job);
        job.work();
        for (int spins = 0; job.done.get() != slices; ++spins) {
            if (spins < OWNER_SPINS) {
                Thread.onSpinWait();
            } else {
                LockSupport.park(job);
            }
        }
        return job.finish();
    }

    /**
     * Returns {@code true} if the calling thread is one of the helpers, which owns no region.
     */
    public static boolean isHelper() {
        return Thread.currentThread() instanceof Helper;
    }

    private static void wakeOne() {
        final Helper helper = IDLE.poll();
        if (helper != null) {
            helper.listed = false;
            LockSupport.unpark(helper);
        }
    }

    /**
     * The work for the indexes {@code [from, to)} of one run.
     */
    @FunctionalInterface
    public interface Slice {

        void run(int from, int to);
    }

    private static final class Job {

        private final int size;
        private final int slices;
        private final Slice body;
        private final Thread owner;
        private final AtomicInteger next = new AtomicInteger();
        private final AtomicInteger done = new AtomicInteger();
        private final AtomicReference<@Nullable Throwable> failure = new AtomicReference<>();

        private Job(final int size, final int slices, final Slice body, final Thread owner) {
            this.size = size;
            this.slices = slices;
            this.body = body;
            this.owner = owner;
        }

        private void work() {
            for (int slice; (slice = this.next.getAndIncrement()) < this.slices; ) {
                this.runSlice(slice);
            }
            JOBS.remove(this);
        }

        private void runSlice(final int slice) {
            try {
                if (slice + 1 < this.slices) {
                    // one more helper per slice taken, so helpers multiply only while they get to run
                    wakeOne();
                }
                final int from = (int) ((long) this.size * slice / this.slices);
                final int to = (int) ((long) this.size * (slice + 1) / this.slices);
                this.body.run(from, to);
            } catch (final Throwable throwable) {
                this.failure.compareAndSet(null, throwable);
            } finally {
                if (this.done.incrementAndGet() == this.slices && Thread.currentThread() != this.owner) {
                    LockSupport.unpark(this.owner);
                }
            }
        }

        private boolean finish() {
            final Throwable throwable = this.failure.get();
            if (throwable == null) {
                return true;
            }
            if (LOGGED_FAILURES.add(this.body.getClass())) {
                LOGGER.error("A tick slice failed; the work was redone on the tick thread", throwable);
            }
            return false;
        }
    }

    private static final class Helper extends Thread {

        private volatile boolean listed;

        private Helper(final int index) {
            super("Canvas Tick Helper #" + index);
            this.setDaemon(true);
        }

        @Override
        public void run() {
            while (true) {
                final Job job = JOBS.peek();
                if (job != null) {
                    job.work();
                    continue;
                }
                if (!this.listed) {
                    this.listed = true;
                    IDLE.offer(this);
                }
                if (JOBS.peek() == null) {
                    LockSupport.park(this);
                }
            }
        }
    }
}
