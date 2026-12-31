package io.canvasmc.canvas.world.chunk;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.util.Random;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Checks that an area is never told to hold none while one of its chunks holds some, wherever in the world it is.
 */
@Normal
public class RareChunksTest {

    @RepeatedTest(4)
    public void findsEveryChunkThatHoldsSome(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        final int reach = repetition.getCurrentRepetition() == 1 ? 200 : 30_000_000;
        final RareChunks chunks = new RareChunks();
        final Long2IntOpenHashMap held = new Long2IntOpenHashMap();
        for (int step = 0; step < 100_000; ++step) {
            final double x = random.nextDouble(-reach, reach);
            final double z = random.nextDouble(-reach, reach);
            final double width = random.nextDouble(0.1, 28.0);
            final AABB box = new AABB(x, 0.0, z, x + width, 1.0, z + width);
            final int chunkX = random.nextInt(Mth.floor(box.minX) - 2, Mth.floor(box.maxX) + 3) >> 4;
            final int chunkZ = random.nextInt(Mth.floor(box.minZ) - 2, Mth.floor(box.maxZ) + 3) >> 4;
            final long key = ChunkPos.pack(chunkX, chunkZ);
            final int change = held.get(key) == 0 || random.nextBoolean() ? 1 : -held.get(key);
            chunks.count(chunkX, chunkZ, change);
            held.addTo(key, change);

            assertEquals(chunks.noneAround(box), chunks.noneIn(RareChunks.chunksAround(box)));
            if (held.get(key) != 0) {
                assertFalse(chunks.noneAround(box));
            }
            if (step % 16 == 0) {
                held.forEach((final Long heldKey, final Integer count) -> chunks.count(ChunkPos.getX(heldKey), ChunkPos.getZ(heldKey), -count));
                held.clear();
            }
        }
    }
}
