package io.canvasmc.canvas.util;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.concurrent.LinkedTransferQueue;

/**
 * Threads that calculate alongside a region's thread, which takes part itself and never waits for one of them.
 *
 * @implNote The region changes nothing the parts read until it has called {@link Split#calculate}, or only what no other part
 *     reads than one that is done. A helper may still be busy with its part by then and read what changes under it, so nothing
 *     it says counts unless it was done in time.
 */
public final class HelperThreads {
    private static final int MAX_THREADS = 4;
    private static final int CORES_PER_THREAD = 4;
    private static final int THREADS = Math.min(MAX_THREADS, Runtime.getRuntime().availableProcessors() / CORES_PER_THREAD);
    private static final LinkedTransferQueue<Split> SPLITS = new LinkedTransferQueue<>();

    static {
        for (int index = 0; index < THREADS; ++index) {
            Thread.ofPlatform().daemon().name("Region Helper #" + index).start(HelperThreads::help);
        }
    }

    private HelperThreads() {
    }

    private static void help() {
        while (true) {
            try {
                SPLITS.take().help();
            } catch (final InterruptedException ignored) {
                // nothing interrupts a helper to end it
            }
        }
    }

    /**
     * A calculation in parts, each of which only reads what the region owns and writes what belongs to the part
     */
    @FunctionalInterface
    public interface Parts {
        void calculate(int part);
    }

    /**
     * One calculation, shared out part by part
     */
    public static final class Split {
        private static final VarHandle NEXT;
        private static final VarHandle HELPERS;
        private static final VarHandle DONE = MethodHandles.arrayElementVarHandle(boolean[].class);

        static {
            try {
                NEXT = MethodHandles.lookup().findVarHandle(Split.class, "next", int.class);
                HELPERS = MethodHandles.lookup().findVarHandle(Split.class, "helpers", int.class);
            } catch (final ReflectiveOperationException exception) {
                throw new ExceptionInInitializerError(exception);
            }
        }

        private final Parts parts;
        private final boolean[] done;
        private volatile int next;
        private volatile int helpers;

        public Split(final int count, final Parts parts) {
            this.parts = parts;
            this.done = new boolean[count];
        }

        /**
         * Calculates until every part is taken, which leaves the parts helpers are still busy with
         */
        public void calculate() {
            this.begin();
            while (this.calculateNext()) ;
        }

        /**
         * Has the helpers begin, for a region that goes through the parts while they are calculated
         */
        public void begin() {
            this.callHelper();
        }

        /**
         * Calculates the next part nobody has taken
         *
         * @return {@code true} if there was one, {@code false} if every part is taken
         */
        public boolean calculateNext() {
            final int part = this.take();
            if (part >= this.done.length) {
                return false;
            }

            this.parts.calculate(part);
            DONE.setRelease(this.done, part, true);
            return true;
        }

        /**
         * Gets if a part was calculated, by whoever took it
         *
         * @param part
         *     the part
         *
         * @return {@code true} if it was, {@code false} if it is up to the region's thread
         */
        public boolean isDone(final int part) {
            return (boolean) DONE.getAcquire(this.done, part);
        }

        private int take() {
            return this.next >= this.done.length ? this.done.length : (int) NEXT.getAndAdd(this, 1);
        }

        // each helper calls the next, so that waking them costs the region's thread one call
        private void callHelper() {
            if (this.next < this.done.length - 1 && this.helpers < THREADS && (int) HELPERS.getAndAdd(this, 1) < THREADS) {
                SPLITS.add(this);
            }
        }

        private void help() {
            this.callHelper();
            for (int part = this.take(); part < this.done.length; part = this.take()) {
                try {
                    this.parts.calculate(part);
                } catch (final Throwable ignored) {
                    // read while it changed, or wrong for the region's thread as well, which finds out for itself
                    continue;
                }
                DONE.setRelease(this.done, part, true);
            }
        }
    }
}
