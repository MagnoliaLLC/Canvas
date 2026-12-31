package io.canvasmc.canvas.world.chunk;

import ca.spottedleaf.moonrise.common.util.CoordinateUtils;
import it.unimi.dsi.fastutil.longs.Long2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.PrimitiveIterator;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

@Normal
class ChunkTableTest {
    private static final int EDGE = 30_000_000 >> 4;

    private static long key(final Random random, final int spread) {
        // around the center, and where a world ends
        final int center = random.nextInt(4) == 0 ? random.nextBoolean() ? EDGE : -EDGE : 0;
        return CoordinateUtils.getChunkKey(center + random.nextInt(-spread, spread), center + random.nextInt(-spread, spread));
    }

    private static void assertHolds(final Long2ReferenceOpenHashMap<Object> expected, final ChunkTable<Object> table) {
        assertEquals(expected.size(), table.size());

        final LongOpenHashSet keys = new LongOpenHashSet();
        for (final PrimitiveIterator.OfLong iterator = table.keyIterator(); iterator.hasNext(); ) {
            assertTrue(keys.add(iterator.nextLong()), "seen twice");
        }
        assertEquals(expected.keySet(), keys);

        int values = 0;
        for (final Iterator<Object> iterator = table.valueIterator(); iterator.hasNext(); ++values) {
            assertTrue(expected.containsValue(iterator.next()));
        }
        assertEquals(expected.size(), values);
    }

    @ParameterizedTest
    @ValueSource(ints = {3, 40, 700})
    void knowsWhatAMapKnows(final int spread) {
        final Random random = new Random(spread);
        final Long2ReferenceOpenHashMap<Object> expected = new Long2ReferenceOpenHashMap<>();
        final ChunkTable<Object> table = new ChunkTable<>();
        for (int phase = 0; phase < 12; ++phase) {
            final int removals = phase % 3 == 2 ? 9 : 3; // of ten changes, so it fills up and empties again
            for (int change = 0; change < 5_000; ++change) {
                final long key = key(random, spread);
                if (random.nextInt(10) < removals) {
                    assertSame(expected.remove(key), table.remove(key));
                } else if (random.nextBoolean()) {
                    final Object value = new Object();
                    assertSame(expected.put(key, value), table.put(key, value));
                } else {
                    final Object value = random.nextBoolean() ? new Object() : null;
                    final Object before = value == null ? expected.remove(key) : expected.put(key, value);
                    assertSame(value, table.compute(key, found -> {
                        assertSame(before, found);
                        return value;
                    }));
                }

                final long other = key(random, spread);
                assertSame(expected.get(other), table.get(other));
            }
            assertHolds(expected, table);
        }

        for (final long key : expected.keySet().toLongArray()) {
            assertNotNull(table.remove(key));
        }
        expected.clear();
        assertHolds(expected, table);
    }

    @Test
    void neverLosesAChunkWhileOthersChange() {
        final ChunkTable<Long> table = new ChunkTable<>();
        final List<Long> staying = new ArrayList<>();
        for (int square = 0; square < 64; ++square) {
            final long key = CoordinateUtils.getChunkKey(square * 48 + 5, -square * 16);
            staying.add(key);
            table.put(key, key);
        }

        final AtomicBoolean done = new AtomicBoolean();
        final List<CompletableFuture<Void>> writers = new ArrayList<>();
        for (int writer = 0; writer < 3; ++writer) {
            final int column = writer; // a chunk is only changed by one of them, but in squares they share
            writers.add(CompletableFuture.runAsync(() -> {
                final Random random = new Random(column);
                final Long2ReferenceOpenHashMap<Long> expected = new Long2ReferenceOpenHashMap<>();
                for (int change = 0; change < 200_000; ++change) {
                    final long key = CoordinateUtils.getChunkKey(random.nextInt(200) * 16 + column, random.nextInt(-6, 6) * 16);
                    if (random.nextBoolean()) {
                        expected.put(key, (Long) key);
                        table.put(key, key);
                    } else {
                        assertEquals(expected.remove(key), table.remove(key));
                    }
                    assertEquals(expected.get(key), table.get(key));
                }
                expected.keySet().forEach(table::remove);
            }));
        }
        final List<CompletableFuture<Void>> readers = new ArrayList<>();
        for (int reader = 0; reader < 2; ++reader) {
            readers.add(CompletableFuture.runAsync(() -> {
                while (!done.get()) {
                    for (final Long key : staying) {
                        assertEquals(key, table.get(key));
                    }
                    final LongOpenHashSet seen = new LongOpenHashSet();
                    for (final Iterator<Long> iterator = table.valueIterator(); iterator.hasNext(); ) {
                        seen.add((long) iterator.next());
                    }
                    assertTrue(seen.containsAll(staying));
                }
            }));
        }

        try {
            CompletableFuture.allOf(writers.toArray(CompletableFuture[]::new)).join();
        } finally {
            done.set(true);
        }
        CompletableFuture.allOf(readers.toArray(CompletableFuture[]::new)).join();
        assertEquals(staying.size(), table.size());
    }

    @Test
    void refusesWhatItCannotHold() {
        final ChunkTable<Object> table = new ChunkTable<>();
        assertThrows(NullPointerException.class, () -> table.put(0L, null));
        assertEquals(0, table.size());
        assertThrows(NoSuchElementException.class, () -> table.valueIterator().next());
        assertThrows(NoSuchElementException.class, () -> table.keyIterator().nextLong());
    }
}
