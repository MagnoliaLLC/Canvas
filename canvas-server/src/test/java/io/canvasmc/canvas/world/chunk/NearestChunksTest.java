package io.canvasmc.canvas.world.chunk;

import ca.spottedleaf.moonrise.common.util.CoordinateUtils;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks the order of waiting chunks against a list that is sorted anew each time.
 */
@Normal
public class NearestChunksTest {

    @Test
    public void takesTheNearestFirst() {
        final Random random = new Random(0L);
        final NearestChunks waiting = new NearestChunks();
        final List<Long> expected = new ArrayList<>();
        int centerX = 0;
        int centerZ = 0;
        waiting.clear(centerX, centerZ);
        for (int step = 0; step < 200_000; ++step) {
            if (random.nextInt(2_000) == 0) {
                expected.clear();
                waiting.clear(centerX = random.nextInt(2_000_000) - 1_000_000, centerZ = random.nextInt(2_000_000) - 1_000_000);
            }

            if (random.nextInt(100) < (step / 1_000 % 2 == 0 ? 60 : 40)) {
                final long chunk = CoordinateUtils.getChunkKey(centerX + random.nextInt(67) - 33, centerZ + random.nextInt(67) - 33);
                waiting.enqueue(chunk);
                expected.add(chunk);
                final int x = centerX;
                final int z = centerZ;
                expected.sort(Comparator.comparingInt(key -> distance(key, x, z))); // stable
            } else if (!expected.isEmpty()) {
                assertEquals(expected.getFirst(), waiting.firstLong());
                assertEquals(expected.removeFirst(), waiting.dequeueLong());
            }
            assertEquals(expected.size(), waiting.size());
            assertEquals(expected.isEmpty(), waiting.isEmpty());
        }
    }

    private static int distance(final long chunk, final int centerX, final int centerZ) {
        final int x = CoordinateUtils.getChunkX(chunk) - centerX;
        final int z = CoordinateUtils.getChunkZ(chunk) - centerZ;
        return x * x + z * z;
    }

    @Test
    public void hasNoneOnceEmpty() {
        final NearestChunks waiting = new NearestChunks();
        assertTrue(waiting.isEmpty());
        assertThrows(NoSuchElementException.class, waiting::firstLong);
        assertThrows(NoSuchElementException.class, waiting::dequeueLong);
        waiting.enqueue(1L);
        assertEquals(1L, waiting.dequeueLong());
        assertThrows(NoSuchElementException.class, waiting::dequeueLong);
    }
}
