package io.canvasmc.canvas.world.chunk;

import ca.spottedleaf.moonrise.common.util.CoordinateUtils;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import java.util.Random;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Checks that the stages of an area moving around are those a map of all its chunks would hold.
 */
@Normal
public class ChunkStagesTest {

    @RepeatedTest(20)
    public void holdsWhatAMapHolds(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        final ChunkStages stages = new ChunkStages();
        final Long2ByteOpenHashMap expected = new Long2ByteOpenHashMap();
        int centerX = random.nextInt(2_000) - 1_000;
        int centerZ = random.nextInt(2_000) - 1_000;
        int distance = 3 + random.nextInt(10);
        stages.move(centerX, centerZ, distance);

        for (int moved = 0; moved < 300; ++moved) {
            for (int changed = 0; changed < 200; ++changed) {
                final long chunk = CoordinateUtils.getChunkKey(centerX + random.nextInt(2 * distance + 1) - distance, centerZ + random.nextInt(2 * distance + 1) - distance);
                final byte stage = (byte) (1 + random.nextInt(5));
                switch (random.nextInt(4)) {
                    case 0 -> assertEquals(expected.remove(chunk), stages.remove(chunk));
                    case 1 -> {
                        final byte from = (byte) (1 + random.nextInt(5));
                        assertEquals(expected.replace(chunk, from, stage), stages.replace(chunk, from, stage));
                    }
                    default -> assertEquals(expected.put(chunk, stage), stages.put(chunk, stage));
                }
            }

            final boolean teleports = random.nextInt(20) == 0;
            final int toX = centerX + (teleports ? random.nextInt(2_000) - 1_000 : random.nextInt(3) - 1);
            final int toZ = centerZ + (teleports ? random.nextInt(2_000) - 1_000 : random.nextInt(3) - 1);
            final int toDistance = random.nextInt(20) == 0 ? 1 + random.nextInt(34) : distance;
            for (int z = centerZ - distance; z <= centerZ + distance; ++z) {
                for (int x = centerX - distance; x <= centerX + distance; ++x) {
                    if (Math.max(Math.abs(x - toX), Math.abs(z - toZ)) > toDistance) {
                        assertEquals(expected.remove(CoordinateUtils.getChunkKey(x, z)), stages.remove(CoordinateUtils.getChunkKey(x, z)));
                    }
                }
            }
            centerX = toX;
            centerZ = toZ;
            distance = toDistance;
            stages.move(centerX, centerZ, distance);

            for (int z = centerZ - distance - 40; z <= centerZ + distance + 40; ++z) {
                for (int x = centerX - distance - 40; x <= centerX + distance + 40; ++x) {
                    assertEquals(expected.get(CoordinateUtils.getChunkKey(x, z)), stages.get(x, z));
                }
            }
        }
    }

    @Test
    public void refusesChunksOutsideOfTheArea() {
        final ChunkStages stages = new ChunkStages();
        stages.move(0, 0, 3);
        assertThrows(IllegalStateException.class, () -> stages.put(CoordinateUtils.getChunkKey(4, 0), (byte) 1));
        assertEquals(0, stages.get(Integer.MIN_VALUE, Integer.MAX_VALUE));
    }
}
