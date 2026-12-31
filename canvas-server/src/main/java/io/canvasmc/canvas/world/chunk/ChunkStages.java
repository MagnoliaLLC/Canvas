package io.canvasmc.canvas.world.chunk;

import ca.spottedleaf.moonrise.common.util.CoordinateUtils;

/**
 * A stage for each chunk of the square area around a player, 0 unless one was set.
 * <p>
 * The area wraps around in an array that holds it as a whole, so it moves along with the player without anything being
 * moved: whatever the area leaves has to be removed first. What is in it takes one byte for each chunk.
 */
public final class ChunkStages {

    private byte[] stages = new byte[1];
    private int mask;
    private int centerX;
    private int centerZ;
    private int distance = -1;

    /**
     * Moves the area, once all stages outside of the new one are removed.
     */
    public void move(final int centerX, final int centerZ, final int distance) {
        final int size = Integer.highestOneBit(2 * distance) << 1;
        if (size > this.mask + 1) {
            final byte[] stages = new byte[size * size];
            for (int z = this.centerZ - this.distance; z <= this.centerZ + this.distance; ++z) {
                for (int x = this.centerX - this.distance; x <= this.centerX + this.distance; ++x) {
                    stages[(z & size - 1) * size | x & size - 1] |= this.stages[this.index(x, z)];
                }
            }
            this.stages = stages;
            this.mask = size - 1;
        }
        this.centerX = centerX;
        this.centerZ = centerZ;
        this.distance = distance;
    }

    private int index(final int x, final int z) {
        return (z & this.mask) * (this.mask + 1) | x & this.mask;
    }

    private boolean covers(final int x, final int z) {
        return Math.abs((long) x - this.centerX) <= this.distance && Math.abs((long) z - this.centerZ) <= this.distance;
    }

    public byte get(final int x, final int z) {
        return this.covers(x, z) ? this.stages[this.index(x, z)] : 0;
    }

    public byte get(final long chunk) {
        return this.get(CoordinateUtils.getChunkX(chunk), CoordinateUtils.getChunkZ(chunk));
    }

    /**
     * Sets the stage of a chunk in the area and returns the one it had.
     */
    public byte put(final long chunk, final byte stage) {
        final int x = CoordinateUtils.getChunkX(chunk);
        final int z = CoordinateUtils.getChunkZ(chunk);
        if (!this.covers(x, z)) {
            throw new IllegalStateException("Chunk " + x + ", " + z + " is not within " + this.distance + " of " + this.centerX + ", " + this.centerZ);
        }
        final int index = this.index(x, z);
        final byte previous = this.stages[index];
        this.stages[index] = stage;
        return previous;
    }

    public byte remove(final long chunk) {
        return this.get(chunk) == 0 ? 0 : this.put(chunk, (byte) 0);
    }

    /**
     * Sets the stage of a chunk if it has the given one, and returns whether it had.
     */
    public boolean replace(final long chunk, final byte from, final byte to) {
        if (this.get(chunk) != from) {
            return false;
        }
        this.put(chunk, to);
        return true;
    }
}
