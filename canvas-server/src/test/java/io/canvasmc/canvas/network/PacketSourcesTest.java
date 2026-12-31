package io.canvasmc.canvas.network;

import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.Random;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that packets are handled in the order they arrived in, whoever they are from.
 */
@Normal
public class PacketSourcesTest {
    private static final class Source {
        private long arrivalNanos;

        private Source(final long arrivalNanos) {
            this.arrivalNanos = arrivalNanos;
        }
    }

    @RepeatedTest(20)
    public void givesTheOneThatWaitsLongest(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        final PacketSources<Source> sources = new PacketSources<>();
        for (int round = 0; round < 5; ++round) {
            final long now = random.nextLong(); // may be about to overflow, as the clock starts anywhere
            final PriorityQueue<Source> expected = new PriorityQueue<>(Comparator.comparingLong(source -> source.arrivalNanos - now));
            sources.start(now);

            // never two at the same time, whose order is open
            final int count = random.nextInt(1, 200);
            final long[] ages = random.longs(0L, 1L << 40).distinct().limit(count).toArray();
            for (final long age : ages) {
                final Source source = new Source(now - age);
                sources.add(source, source.arrivalNanos);
                expected.add(source);
            }

            while (!expected.isEmpty()) {
                final Source first = expected.poll();
                assertEquals(first, sources.first());
                final long age = now - first.arrivalNanos;
                if (age > 1L && random.nextInt(3) != 0) {
                    first.arrivalNanos = now - random.nextLong(age);
                    sources.updateFirst(first.arrivalNanos);
                    expected.add(first);
                } else {
                    assertEquals(first, sources.removeFirst());
                }
            }
            assertTrue(sources.isEmpty());
        }
    }

    @Test
    public void startsAnewWithSomeLeft() {
        final PacketSources<String> sources = new PacketSources<>();
        sources.start(100L);
        sources.add("left", 10L);
        sources.start(200L);
        assertTrue(sources.isEmpty());

        sources.add("recent", 150L);
        sources.add("ancient", 200L - PacketSources.MAX_AGE - 5L);
        assertEquals("ancient", sources.removeFirst());
        assertEquals("recent", sources.removeFirst());
        assertTrue(sources.isEmpty());
    }
}
