package io.canvasmc.canvas.util;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicIntegerArray;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@Normal
@Timeout(value = 30, unit = TimeUnit.SECONDS)
public class HelperThreadsTest {
    private static final int PARTS = 64;

    @Test
    void everyPartIsCalculatedByOneThread() {
        for (int round = 0; round < 2000; ++round) {
            final AtomicIntegerArray calculated = new AtomicIntegerArray(PARTS);
            final HelperThreads.Split split = new HelperThreads.Split(PARTS, calculated::incrementAndGet);
            split.calculate();
            for (int part = 0; part < PARTS; ++part) {
                while (!split.isDone(part)) {
                    Thread.onSpinWait();
                }
                assertEquals(1, calculated.get(part));
            }
        }
    }

    @Test
    void whatAPartWroteIsSeenOnceItIsDone() {
        final int[] written = new int[PARTS];
        for (int round = 1; round < 2000; ++round) {
            final int value = round;
            final HelperThreads.Split split = new HelperThreads.Split(PARTS, part -> written[part] = value);
            split.calculate();
            for (int part = 0; part < PARTS; ++part) {
                while (!split.isDone(part)) {
                    Thread.onSpinWait();
                }
                assertEquals(value, written[part]);
            }
        }
    }

    @Test
    void whatIsDoneCanBeUsedWhileTheRestIsCalculated() {
        for (int round = 0; round < 2000; ++round) {
            final int[] written = new int[PARTS];
            final AtomicIntegerArray calculated = new AtomicIntegerArray(PARTS);
            final HelperThreads.Split split = new HelperThreads.Split(PARTS, part -> {
                written[part] = part + 1;
                calculated.incrementAndGet(part);
            });
            split.begin();
            for (int part = 0; part < PARTS; ++part) {
                while (!split.isDone(part)) {
                    split.calculateNext();
                }
                assertEquals(part + 1, written[part]);
                assertEquals(1, calculated.get(part));
            }
            assertFalse(split.calculateNext());
        }
    }

    @Test
    void aHelperThatIsLateIsNotWaitedFor() throws InterruptedException {
        assumeTrue(Runtime.getRuntime().availableProcessors() >= 4, "too few cores for a helper");
        final Thread region = Thread.currentThread();
        final CountDownLatch helping = new CountDownLatch(1);
        final CountDownLatch released = new CountDownLatch(1);
        final HelperThreads.Split split = new HelperThreads.Split(2, part -> {
            try {
                if (Thread.currentThread() == region) {
                    helping.await();
                } else {
                    helping.countDown();
                    released.await();
                }
            } catch (final InterruptedException exception) {
                throw new IllegalStateException(exception);
            }
        });

        split.calculate();
        assertTrue(split.isDone(0) != split.isDone(1), "one part is the helper's, which is still busy");
        released.countDown();
        while (!split.isDone(0) || !split.isDone(1)) {
            Thread.onSpinWait();
        }
    }

    @Test
    void aPartAHelperFailedIsLeftToTheRegion() throws InterruptedException {
        assumeTrue(Runtime.getRuntime().availableProcessors() >= 4, "too few cores for a helper");
        final Thread region = Thread.currentThread();
        final CountDownLatch failing = new CountDownLatch(1);
        final boolean[] regions = new boolean[2];
        final HelperThreads.Split split = new HelperThreads.Split(2, part -> {
            if (Thread.currentThread() != region) {
                failing.countDown();
                throw new ArrayIndexOutOfBoundsException(part);
            }
            regions[part] = true;
            try {
                failing.await();
            } catch (final InterruptedException exception) {
                throw new IllegalStateException(exception);
            }
        });

        split.calculate();
        assertEquals(regions[0], split.isDone(0));
        assertEquals(regions[1], split.isDone(1));
    }

    @Test
    void theRegionsOwnFailureIsThrown() {
        final HelperThreads.Split split = new HelperThreads.Split(1, part -> {
            throw new IllegalStateException("part " + part);
        });
        assertThrows(IllegalStateException.class, split::calculate);
    }
}
