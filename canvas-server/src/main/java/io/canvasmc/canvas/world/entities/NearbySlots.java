package io.canvasmc.canvas.world.entities;

import ca.spottedleaf.moonrise.common.list.ReferenceList;
import java.util.Arrays;
import java.util.Objects;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;

/**
 * Who is near a chunk for each of a number of distances, by {@link ViewerSlots} slot, read off the two lines of chunks that
 * cross in it
 */
public final class NearbySlots {
    private static final int WORD_SHIFT = 6;

    private final ViewerSlots slots;
    private final NearbyAreas.Line alongX;
    private final NearbyAreas.Line alongZ;
    private @Nullable Listed @Nullable [] lists;

    /**
     * Creates it for a chunk that somebody is near, and for as long as somebody is
     *
     * @param slots
     *     the region's players
     * @param areas
     *     the chunks they are near
     * @param chunkX
     *     the chunk's x coordinate
     * @param chunkZ
     *     the chunk's z coordinate
     */
    public NearbySlots(final ViewerSlots slots, final NearbyAreas areas, final int chunkX, final int chunkZ) {
        this.slots = slots;
        this.alongX = Objects.requireNonNull(areas.alongX(chunkX));
        this.alongZ = Objects.requireNonNull(areas.alongZ(chunkZ));
    }

    public boolean contains(final int distance, final int slot) {
        return (this.word(distance, slot >>> WORD_SHIFT) & 1L << slot) != 0L;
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
        final long[] nearX = this.alongX.near(distance);
        final long[] nearZ = this.alongZ.near(distance);
        return word < nearX.length && word < nearZ.length ? nearX[word] & nearZ[word] : 0L;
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
        final long[] nearX = this.alongX.near(distance);
        final long[] nearZ = this.alongZ.near(distance);
        for (int word = Math.min(Math.min(nearX.length, nearZ.length), slots.length) - 1; word >= 0; --word) {
            if ((nearX[word] & nearZ[word] & slots[word]) != 0L) {
                return true;
            }
        }
        return false;
    }

    public boolean isEmpty(final int distance) {
        return this.next(distance, 0) == -1;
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
        final long[] nearX = this.alongX.near(distance);
        final long[] nearZ = this.alongZ.near(distance);
        final int words = Math.min(nearX.length, nearZ.length);
        for (int word = from >>> WORD_SHIFT, shift = from; word < words; ++word, shift = 0) {
            final long left = (nearX[word] & nearZ[word]) >>> shift << shift;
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
        int slot = this.next(distance, 0);
        if (slot == -1) {
            return null;
        }

        final int changesX = this.alongX.changes(distance);
        final int changesZ = this.alongZ.changes(distance);
        if (this.lists == null) {
            this.lists = new Listed[distance + 1];
        } else if (distance >= this.lists.length) {
            this.lists = Arrays.copyOf(this.lists, distance + 1);
        }
        final Listed listed = this.lists[distance];
        if (listed != null && listed.changesX == changesX && listed.changesZ == changesZ) {
            return listed.players;
        }

        final ReferenceList<ServerPlayer> players = new ReferenceList<>(new ServerPlayer[4]);
        for (; slot != -1; slot = this.next(distance, slot + 1)) {
            players.add(this.player(slot));
        }
        this.lists[distance] = new Listed(players, changesX, changesZ);
        return players;
    }

    private record Listed(ReferenceList<ServerPlayer> players, int changesX, int changesZ) {
    }
}
