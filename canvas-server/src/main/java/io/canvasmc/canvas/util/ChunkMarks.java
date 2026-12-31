package io.canvasmc.canvas.util;

import java.util.Arrays;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;

/**
 * Chunks one pass over a region is done with, so that whoever looks into the same chunk later in that pass can leave
 * it out without reading anything of it. A chunk may also be done for all but those in an area.
 *
 * <p>Chunks far apart share a place, the one marked last keeps it and the other counts as not marked again.
 */
public final class ChunkMarks {
    private static final int BOUNDS = 4;
    private static final int SIDE_BITS = 5;
    private static final int SIDE_MASK = (1 << SIDE_BITS) - 1;
    private static final long NONE = ChunkPos.pack(Integer.MIN_VALUE, Integer.MIN_VALUE);

    /** The number of places the chunks share */
    public static final int PLACES = 1 << (SIDE_BITS << 1);

    private final long[] marked = new long[PLACES];
    // the lowest X and Z and the highest X and Z somebody has to reach for each of them to matter to them
    private final double[] areas = new double[BOUNDS * this.marked.length];

    public ChunkMarks() {
        this.clear();
    }

    public void clear() {
        Arrays.fill(this.marked, NONE);
    }

    /**
     * Marks a chunk for everybody who isn't in an area
     *
     * @param chunkX
     *     the X coordinate of the chunk
     * @param chunkZ
     *     the Z coordinate of the chunk
     * @param minX
     *     the lowest X coordinate of the area
     * @param minZ
     *     the lowest Z coordinate of the area
     * @param maxX
     *     the highest X coordinate of the area
     * @param maxZ
     *     the highest Z coordinate of the area
     */
    public void markOutside(final int chunkX, final int chunkZ, final double minX, final double minZ, final double maxX, final double maxZ) {
        final int place = placeOf(chunkX, chunkZ);
        final int area = place * BOUNDS;
        this.marked[place] = ChunkPos.pack(chunkX, chunkZ);
        this.areas[area] = minX;
        this.areas[area + 1] = minZ;
        this.areas[area + 2] = maxX;
        this.areas[area + 3] = maxZ;
    }

    /**
     * Gets if a chunk is marked for anybody
     *
     * @param chunkX
     *     the X coordinate of the chunk
     * @param chunkZ
     *     the Z coordinate of the chunk
     *
     * @return {@code true} if it is, {@code false} otherwise
     */
    public boolean isKnown(final int chunkX, final int chunkZ) {
        return this.marked[placeOf(chunkX, chunkZ)] == ChunkPos.pack(chunkX, chunkZ);
    }

    /**
     * Gets if a chunk is marked for somebody
     *
     * @param chunkX
     *     the X coordinate of the chunk
     * @param chunkZ
     *     the Z coordinate of the chunk
     * @param box
     *     where they are
     *
     * @return {@code true} if they can leave it out, otherwise {@code false}
     */
    public boolean isMarked(final int chunkX, final int chunkZ, final AABB box) {
        final int place = placeOf(chunkX, chunkZ);
        if (this.marked[place] != ChunkPos.pack(chunkX, chunkZ)) {
            return false;
        }

        final int area = place * BOUNDS;
        return !(box.maxX >= this.areas[area] && box.maxZ >= this.areas[area + 1] && box.minX <= this.areas[area + 2] && box.minZ <= this.areas[area + 3]);
    }

    /**
     * Gets the place of a chunk
     *
     * @param chunkX
     *     the X coordinate of the chunk
     * @param chunkZ
     *     the Z coordinate of the chunk
     *
     * @return a number below {@link #PLACES} that chunks close to each other don't share
     */
    public static int placeOf(final int chunkX, final int chunkZ) {
        return (chunkZ & SIDE_MASK) << SIDE_BITS | chunkX & SIDE_MASK;
    }
}
