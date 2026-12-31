package io.canvasmc.canvas.world.chunk;

import ca.spottedleaf.moonrise.common.util.CoordinateUtils;
import java.util.Arrays;
import java.util.NoSuchElementException;

/**
 * Chunks waiting for their turn, the nearest to a center first, and of those as far away the one that came first. Used by
 * the thread ticking the player they are for.
 *
 * @implNote What comes is mostly farther away than what waits already, so its place is looked for from the end.
 */
public final class NearestChunks {
    private static final int FIRST_CAPACITY = 16;
    private static final int KEPT_CAPACITY = 64;
    private static final long[] NO_CHUNKS = new long[0];
    private static final int[] NO_DISTANCES = new int[0];

    private long[] chunks = NO_CHUNKS;
    private int[] distances = NO_DISTANCES;
    private int first;
    private int end;
    private int centerX;
    private int centerZ;

    /**
     * Forgets the chunks, those to come are ordered around the center
     *
     * @param centerX
     *     the x coordinate of the center's chunk
     * @param centerZ
     *     the z coordinate of the center's chunk
     */
    public void clear(final int centerX, final int centerZ) {
        this.centerX = centerX;
        this.centerZ = centerZ;
        this.empty();
    }

    private void empty() {
        this.first = this.end = 0;
        if (this.chunks.length > KEPT_CAPACITY) {
            // only that large for as long as everything around a player is new
            this.chunks = NO_CHUNKS;
            this.distances = NO_DISTANCES;
        }
    }

    public boolean isEmpty() {
        return this.first == this.end;
    }

    public int size() {
        return this.end - this.first;
    }

    public void enqueue(final long chunk) {
        if (this.end == this.chunks.length) {
            this.makeRoom();
        }

        final int distanceX = CoordinateUtils.getChunkX(chunk) - this.centerX;
        final int distanceZ = CoordinateUtils.getChunkZ(chunk) - this.centerZ;
        final int distance = distanceX * distanceX + distanceZ * distanceZ;
        int place = this.end++;
        for (; place > this.first && this.distances[place - 1] > distance; --place) {
            this.chunks[place] = this.chunks[place - 1];
            this.distances[place] = this.distances[place - 1];
        }
        this.chunks[place] = chunk;
        this.distances[place] = distance;
    }

    private void makeRoom() {
        final int size = this.size();
        final int capacity = size > this.chunks.length >> 1 ? size << 1 : Math.max(FIRST_CAPACITY, this.chunks.length);
        final long[] chunks = capacity == this.chunks.length ? this.chunks : new long[capacity];
        final int[] distances = capacity == this.chunks.length ? this.distances : new int[capacity];
        System.arraycopy(this.chunks, this.first, chunks, 0, size);
        System.arraycopy(this.distances, this.first, distances, 0, size);
        this.chunks = chunks;
        this.distances = distances;
        this.first = 0;
        this.end = size;
    }

    public long firstLong() {
        if (this.isEmpty()) {
            throw new NoSuchElementException();
        }
        return this.chunks[this.first];
    }

    public long dequeueLong() {
        final long chunk = this.firstLong();
        if (++this.first == this.end) {
            this.empty();
        }
        return chunk;
    }

    @Override
    public String toString() {
        return Arrays.toString(Arrays.copyOfRange(this.chunks, this.first, this.end));
    }
}
