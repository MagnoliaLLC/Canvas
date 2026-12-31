package io.canvasmc.canvas.world.chunk;

import java.util.concurrent.atomic.AtomicIntegerArray;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;

/**
 * How many of something rarely found each chunk of a world holds, in a table small enough to stay close to the CPU. It is
 * asked before the chunks themselves are.
 *
 * @implNote Chunks far apart share a count, so an area without any is only told when there are none in all of them. A chunk
 *     is counted for by the region that owns it, and asked about by the same.
 */
public final class RareChunks {
    private static final int SIDE_SHIFT = 6;
    private static final int SIDE_MASK = (1 << SIDE_SHIFT) - 1;

    private final AtomicIntegerArray counts = new AtomicIntegerArray(1 << SIDE_SHIFT * 2);

    // chunks close to each other never share a count, and each tile of chunks is moved to somewhere else than the others
    private static int index(final int chunkX, final int chunkZ) {
        final int tile = (chunkX >> SIDE_SHIFT) * 0x9E3779B1 + (chunkZ >> SIDE_SHIFT) * 0x85EBCA6B;
        return chunkX + (tile >>> 26) & SIDE_MASK | (chunkZ + (tile >>> 20) & SIDE_MASK) << SIDE_SHIFT;
    }

    /**
     * Counts for a chunk
     *
     * @param chunkX
     *     the X coordinate of the chunk
     * @param chunkZ
     *     the Z coordinate of the chunk
     * @param change
     *     how many more it holds, negative for less
     */
    public void count(final int chunkX, final int chunkZ, final int change) {
        if (change != 0) {
            this.counts.getAndAdd(index(chunkX, chunkZ), change);
        }
    }

    /**
     * Gets if the chunks hold none
     *
     * @param minChunkX
     *     the lowest X coordinate of the chunks
     * @param minChunkZ
     *     the lowest Z coordinate of the chunks
     * @param maxChunkX
     *     the highest X coordinate of the chunks
     * @param maxChunkZ
     *     the highest Z coordinate of the chunks
     *
     * @return {@code true} if none of them holds any, {@code false} if one of them may
     */
    public boolean noneIn(final int minChunkX, final int minChunkZ, final int maxChunkX, final int maxChunkZ) {
        for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; ++chunkZ) {
            for (int chunkX = minChunkX; chunkX <= maxChunkX; ++chunkX) {
                if (this.counts.getPlain(index(chunkX, chunkZ)) != 0) {
                    return false;
                }
            }
        }

        return true;
    }

    /**
     * Gets which chunks a search for entities in the box looks through
     *
     * @param box
     *     the box, at most 28 blocks wide
     *
     * @return the chunks in one number
     */
    public static long chunksAround(final AABB box) {
        final long minX = Mth.floor(box.minX) - 2 >> 4;
        final long minZ = Mth.floor(box.minZ) - 2 >> 4;
        final long moreX = (Mth.floor(box.maxX) + 2 >> 4) - minX;
        final long moreZ = (Mth.floor(box.maxZ) + 2 >> 4) - minZ;
        return minX & 0x3FFFFFFF | (minZ & 0x3FFFFFFF) << 30 | moreX << 60 | moreZ << 62;
    }

    /**
     * Gets if the chunks hold none
     *
     * @param chunks
     *     what {@link #chunksAround(AABB)} gave
     *
     * @return {@code true} if none of them holds any, {@code false} if one of them may
     */
    public boolean noneIn(final long chunks) {
        final int minX = (int) chunks << 2 >> 2;
        final int minZ = (int) (chunks >>> 30) << 2 >> 2;
        return this.noneIn(minX, minZ, minX + ((int) (chunks >>> 60) & 0x3), minZ + (int) (chunks >>> 62));
    }

    /**
     * Gets if a search for entities in the box finds none, whatever its height
     *
     * @param box
     *     the box
     *
     * @return {@code true} if there are none to find, {@code false} if there may be some
     */
    public boolean noneAround(final AABB box) {
        // entities are searched for from as far as 2 blocks outside
        return this.noneIn(Mth.floor(box.minX) - 2 >> 4, Mth.floor(box.minZ) - 2 >> 4, Mth.floor(box.maxX) + 2 >> 4, Mth.floor(box.maxZ) + 2 >> 4);
    }
}
