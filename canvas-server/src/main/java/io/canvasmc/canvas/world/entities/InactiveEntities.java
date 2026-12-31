package io.canvasmc.canvas.world.entities;

import io.canvasmc.canvas.util.ChunkMarks;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.Arrays;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;

/**
 * The entities in each chunk that nobody has activated yet in one pass over a region's players, so that a player only looks
 * at those, and only in chunks where one of them is in range.
 */
public final class InactiveEntities {
    private static final int FEWEST = 16;

    private final ChunkMarks marks = new ChunkMarks();
    private final Entity[][] entities = new Entity[ChunkMarks.PLACES][];
    private final int[] counts = new int[ChunkMarks.PLACES];
    private final IntArrayList used = new IntArrayList(); // places with a list

    /**
     * Forgets all of them
     */
    public void clear() {
        this.marks.clear();
        for (int index = 0; index < this.used.size(); ++index) {
            final int place = this.used.getInt(index);
            Arrays.fill(this.entities[place], 0, this.counts[place], null);
            this.counts[place] = 0;
        }
        this.used.clear();
    }

    /**
     * Gets if none that is left in a chunk is in range of a player
     *
     * @param chunkX
     *     the X coordinate of the chunk
     * @param chunkZ
     *     the Z coordinate of the chunk
     * @param box
     *     the player's box
     *
     * @return {@code true} if none is, {@code false} if one may be or nobody looked there yet
     */
    public boolean noneInRange(final int chunkX, final int chunkZ, final AABB box) {
        return this.marks.isMarked(chunkX, chunkZ, box);
    }

    /**
     * Gets those that are left in a chunk
     *
     * @param chunkX
     *     the X coordinate of the chunk
     * @param chunkZ
     *     the Z coordinate of the chunk
     *
     * @return an array that starts with them, or {@code null} if nobody looked there yet
     */
    public Entity @Nullable [] left(final int chunkX, final int chunkZ) {
        return this.marks.isKnown(chunkX, chunkZ) ? this.entities[ChunkMarks.placeOf(chunkX, chunkZ)] : null;
    }

    /**
     * Gets how many are left in a chunk
     *
     * @param chunkX
     *     the X coordinate of the chunk
     * @param chunkZ
     *     the Z coordinate of the chunk
     *
     * @return the number of those that are {@link #left(int, int) left}
     */
    public int count(final int chunkX, final int chunkZ) {
        return this.counts[ChunkMarks.placeOf(chunkX, chunkZ)];
    }

    /**
     * Gets where to put those that are left in a chunk, each no later than where it was among those left before
     *
     * @param chunkX
     *     the X coordinate of the chunk
     * @param chunkZ
     *     the Z coordinate of the chunk
     * @param most
     *     how many can be left
     *
     * @return an array with room for them
     */
    public Entity[] room(final int chunkX, final int chunkZ, final int most) {
        final int place = ChunkMarks.placeOf(chunkX, chunkZ);
        Entity[] room = this.entities[place];
        if (room == null || room.length < most) {
            room = this.entities[place] = new Entity[Math.max(FEWEST, most + (most >> 1))];
        }
        return room;
    }

    /**
     * Remembers those that are left in a chunk
     *
     * @param chunkX
     *     the X coordinate of the chunk
     * @param chunkZ
     *     the Z coordinate of the chunk
     * @param count
     *     how many of them there are in the chunk's {@link #room(int, int, int) room}
     * @param minX
     *     the lowest X coordinate a player has to reach to be in range of one
     * @param minZ
     *     the lowest Z coordinate
     * @param maxX
     *     the highest X coordinate
     * @param maxZ
     *     the highest Z coordinate
     */
    public void leave(final int chunkX, final int chunkZ, final int count, final double minX, final double minZ, final double maxX, final double maxZ) {
        final int place = ChunkMarks.placeOf(chunkX, chunkZ);
        final int before = this.counts[place];
        if (count < before) {
            Arrays.fill(this.entities[place], count, before, null);
        }
        if (before == 0 && count != 0) {
            this.used.add(place);
        }
        this.counts[place] = count;
        this.marks.markOutside(chunkX, chunkZ, minX, minZ, maxX, maxZ);
    }

    /**
     * Remembers that there is none to activate in a chunk, wherever a player is
     *
     * @param chunkX
     *     the X coordinate of the chunk
     * @param chunkZ
     *     the Z coordinate of the chunk
     */
    public void leaveNone(final int chunkX, final int chunkZ) {
        this.leave(chunkX, chunkZ, 0, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY);
    }
}
