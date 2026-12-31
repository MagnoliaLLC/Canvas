package io.canvasmc.canvas.world.entities;

import ca.spottedleaf.moonrise.common.list.ReferenceList;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;

/**
 * Who is near a chunk for each of a number of distances, a bit per {@link ViewerSlots} slot, so that a player who crosses
 * into another chunk flips a bit in the chunks around it instead of moving through a list in each.
 */
public final class NearbySlots {
    private static final int WORD_SHIFT = 6;

    private final ViewerSlots slots;
    private final int distances;
    private final @Nullable ReferenceList<ServerPlayer>[] lists;
    private long[] near; // how many are near for the first distance and its words, then those of the next
    private int words = 1;
    private int filled;
    private boolean listed;

    @SuppressWarnings("unchecked")
    public NearbySlots(final ViewerSlots slots, final int distances) {
        this.slots = slots;
        this.distances = distances;
        this.lists = new ReferenceList[distances];
        this.near = new long[distances << 1];
    }

    private int first(final int distance) {
        return distance * (this.words + 1) + 1;
    }

    private void changed(final int distance) {
        if (this.listed) {
            this.lists[distance] = null;
        }
    }

    /**
     * Records that the slot's player came near
     *
     * @param distance
     *     the distance
     * @param slot
     *     the slot
     *
     * @return {@code true} if it was not near before, {@code false} otherwise
     */
    public boolean add(final int distance, final int slot) {
        final int word = slot >>> WORD_SHIFT;
        if (word >= this.words) {
            this.grow(Math.max(word + 1, this.words << 1));
        }

        final int first = this.first(distance);
        final int index = first + word;
        final long before = this.near[index];
        final long after = before | 1L << slot;
        if (before == after) {
            return false;
        }

        this.near[index] = after;
        this.changed(distance);
        if (this.near[first - 1]++ == 0L) {
            ++this.filled;
        }
        return true;
    }

    private void grow(final int words) {
        final long[] near = new long[this.distances * (words + 1)];
        for (int distance = 0; distance < this.distances; ++distance) {
            System.arraycopy(this.near, distance * (this.words + 1), near, distance * (words + 1), this.words + 1);
        }
        this.near = near;
        this.words = words;
    }

    /**
     * Records that the slot's player left
     *
     * @param distance
     *     the distance
     * @param slot
     *     the slot
     *
     * @return {@code true} if it was near before, {@code false} otherwise
     */
    public boolean remove(final int distance, final int slot) {
        if (!this.contains(distance, slot)) {
            return false;
        }

        final int first = this.first(distance);
        this.near[first + (slot >>> WORD_SHIFT)] &= ~(1L << slot);
        this.changed(distance);
        if (--this.near[first - 1] == 0L) {
            --this.filled;
        }
        return true;
    }

    public boolean contains(final int distance, final int slot) {
        final int word = slot >>> WORD_SHIFT;
        return word < this.words && (this.near[this.first(distance) + word] & 1L << slot) != 0L;
    }

    /**
     * Gets who is near among a word of slots
     *
     * @param distance
     *     the distance
     * @param word
     *     the word
     *
     * @return the slots
     */
    public long word(final int distance, final int word) {
        return word < this.words ? this.near[this.first(distance) + word] : 0L;
    }

    /**
     * Gets if the player of any of the slots is near
     *
     * @param distance
     *     the distance
     * @param slots
     *     the slots, a bit for each
     *
     * @return {@code true} if one is, {@code false} otherwise
     */
    public boolean anyOf(final int distance, final long[] slots) {
        final int first = this.first(distance);
        for (int word = Math.min(this.words, slots.length) - 1; word >= 0; --word) {
            if ((this.near[first + word] & slots[word]) != 0L) {
                return true;
            }
        }
        return false;
    }

    public int size(final int distance) {
        return (int)this.near[this.first(distance) - 1];
    }

    public boolean isEmpty() {
        return this.filled == 0;
    }

    /**
     * Gets the next slot whose player is near
     *
     * @param distance
     *     the distance
     * @param from
     *     the first slot to look at
     *
     * @return the slot, or {@code -1} if there are no more
     */
    public int next(final int distance, final int from) {
        final int first = this.first(distance);
        for (int word = from >>> WORD_SHIFT, shift = from; word < this.words; ++word, shift = 0) {
            final long left = this.near[first + word] >>> shift << shift;
            if (left != 0L) {
                return (word << WORD_SHIFT) + Long.numberOfTrailingZeros(left);
            }
        }
        return -1;
    }

    /**
     * Gets the player of a slot that is near
     *
     * @param slot
     *     the slot
     *
     * @return the player
     */
    public ServerPlayer player(final int slot) {
        return this.slots.player(slot);
    }

    /**
     * Lists who is near, for callers that need them all at once
     *
     * @param distance
     *     the distance
     *
     * @return the players, or {@code null} if there are none
     */
    public @Nullable ReferenceList<ServerPlayer> players(final int distance) {
        final int size = this.size(distance);
        if (size == 0 || this.lists[distance] != null) {
            return this.lists[distance];
        }

        final ReferenceList<ServerPlayer> players = new ReferenceList<>(new ServerPlayer[size]);
        for (int slot = this.next(distance, 0); slot != -1; slot = this.next(distance, slot + 1)) {
            players.add(this.player(slot));
        }
        this.lists[distance] = players;
        this.listed = true;
        return players;
    }
}
