package io.canvasmc.canvas.world.entities;

import java.util.Arrays;

/**
 * Whose sight of which entities changed, a word of {@link ViewerSlots} slots at a time and in the order it was found.
 */
public final class ViewerChanges {
    /**
     * Stands for an entity whose viewers have to be looked at by the region's thread
     */
    public static final int UNKNOWN = -1;
    /**
     * Stands ahead of the changes of an entity that may come to rest
     */
    public static final int MAY_REST = -2;
    private static final int INITIAL_SIZE = 32;

    private final double[] scratch = new double[Long.SIZE];
    private int[] entities = new int[INITIAL_SIZE];
    private int[] words = new int[INITIAL_SIZE];
    private long[] changed = new long[INITIAL_SIZE];
    private int size;

    public void clear() {
        this.size = 0;
    }

    public void add(final int entity, final int word, final long changed) {
        if (this.size == this.entities.length) {
            this.entities = Arrays.copyOf(this.entities, this.size << 1);
            this.words = Arrays.copyOf(this.words, this.size << 1);
            this.changed = Arrays.copyOf(this.changed, this.size << 1);
        }

        this.entities[this.size] = entity;
        this.words[this.size] = word;
        this.changed[this.size++] = changed;
    }

    public int size() {
        return this.size;
    }

    public int entity(final int index) {
        return this.entities[index];
    }

    /**
     * Gets which word the changes are in
     *
     * @param index
     *     the index of the change
     *
     * @return the word, {@link #UNKNOWN} or {@link #MAY_REST}
     */
    public int word(final int index) {
        return this.words[index];
    }

    public long changed(final int index) {
        return this.changed[index];
    }

    /**
     * Gets room to measure a word's distances in, for whoever writes the changes
     *
     * @return the room
     */
    double[] scratch() {
        return this.scratch;
    }
}
