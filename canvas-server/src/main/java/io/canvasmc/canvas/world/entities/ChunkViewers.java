package io.canvasmc.canvas.world.entities;

import java.util.Arrays;

/**
 * Which players of a region a chunk was sent to, and which of them are in range of anything in it, by {@link ViewerSlots}
 * slot. An entity only measures the distance to the players for whom the range ends inside its chunk.
 */
public final class ChunkViewers {
    private static final double SIZE = 16.0;
    private static final double SLACK = ViewerSlots.SLACK + 0.01;
    private static final int MAX_RANGES = 8;
    private static final Range[] NO_RANGES = new Range[0];

    private final double minX;
    private final double minZ;
    private final NearbySlots near;
    private final int viewed;
    private long[] holders = new long[1];
    private Range[] ranges = NO_RANGES;
    private int nextRange;

    /**
     * Creates it for a chunk nobody is known to have yet
     *
     * @param chunkX
     *     the chunk's x coordinate
     * @param chunkZ
     *     the chunk's z coordinate
     * @param near
     *     who is near the chunk
     * @param viewed
     *     the distance from which they view it
     */
    public ChunkViewers(final int chunkX, final int chunkZ, final NearbySlots near, final int viewed) {
        this.near = near;
        this.viewed = viewed;
        this.minX = chunkX << 4;
        this.minZ = chunkZ << 4;
    }

    /**
     * Gets who has the chunk and is to be shown what is in it
     *
     * @param word
     *     the word of slots
     *
     * @return the slots
     */
    public long sent(final int word) {
        return this.holders(word) & this.near.word(this.viewed, word);
    }

    /**
     * Records whether the slot's player has the chunk, even if it lies just outside its view distance
     *
     * @param slot
     *     the slot
     * @param holds
     *     whether the player has it
     */
    public void holds(final int slot, final boolean holds) {
        this.holders = with(this.holders, slot, holds);
    }

    public long holders(final int word) {
        return word < this.holders.length ? this.holders[word] : 0L;
    }

    private static long[] with(final long[] words, final int slot, final boolean value) {
        final int word = slot >>> 6;
        if (word >= words.length && !value) {
            return words;
        }

        final long[] fitting = word < words.length ? words : Arrays.copyOf(words, Math.max(word + 1, words.length << 1));
        ViewerSlots.set(fitting, slot, value);
        return fitting;
    }

    /**
     * Gets who is in range of the chunk's entities that are shown from that far
     *
     * @param slots
     *     the region's players
     * @param blocks
     *     the range, in blocks
     *
     * @return the range, good until the players are placed again
     */
    public Range range(final ViewerSlots slots, final int blocks) {
        for (final Range range : this.ranges) {
            if (range.blocks == blocks) {
                range.update(slots, this.minX, this.minZ);
                return range;
            }
        }

        final Range range = new Range(blocks);
        range.update(slots, this.minX, this.minZ);
        if (this.ranges.length < MAX_RANGES) {
            this.ranges = Arrays.copyOf(this.ranges, this.ranges.length + 1);
            this.ranges[this.ranges.length - 1] = range;
        } else {
            this.ranges[this.nextRange++ % MAX_RANGES] = range;
        }

        return range;
    }

    /**
     * The players around a chunk split by whether a range from anywhere in the chunk always or sometimes reaches them
     */
    public static final class Range {
        private final int blocks;
        private long[] always = new long[0];
        private long[] sometimes = new long[0];
        private long nextMove = -1L;

        private Range(final int blocks) {
            this.blocks = blocks;
        }

        public long always(final int word) {
            return this.always[word];
        }

        public long sometimes(final int word) {
            return this.sometimes[word];
        }

        private void update(final ViewerSlots slots, final double minX, final double minZ) {
            final long end = slots.nextMove();
            if (this.nextMove == end && this.always.length == slots.words()) {
                return;
            }

            if (this.nextMove < slots.firstMove() || this.always.length != slots.words()) {
                this.always = new long[slots.words()];
                this.sometimes = new long[slots.words()];
                for (int slot = 0; slot < slots.size(); ++slot) {
                    this.measure(slots, slot, minX, minZ);
                }
            } else {
                for (long move = this.nextMove; move < end; ++move) {
                    this.measure(slots, slots.movedSlot(move), minX, minZ);
                }
            }

            this.nextMove = end;
        }

        private void measure(final ViewerSlots slots, final int slot, final double minX, final double minZ) {
            final double x = slots.anchorX(slot) - minX;
            final double z = slots.anchorZ(slot) - minZ;
            final double nearX = Math.max(0.0, Math.max(-x, x - SIZE));
            final double nearZ = Math.max(0.0, Math.max(-z, z - SIZE));
            final double farX = Math.max(Math.abs(x), Math.abs(x - SIZE));
            final double farZ = Math.max(Math.abs(z), Math.abs(z - SIZE));
            final double range = Math.min(this.blocks, slots.viewRange(slot));
            final double inner = range - SLACK;
            final double outer = range + SLACK;
            final boolean always = inner > 0.0 && farX * farX + farZ * farZ <= inner * inner;
            ViewerSlots.set(this.always, slot, always);
            ViewerSlots.set(this.sometimes, slot, !always && outer > 0.0 && nearX * nearX + nearZ * nearZ <= outer * outer);
        }
    }
}
