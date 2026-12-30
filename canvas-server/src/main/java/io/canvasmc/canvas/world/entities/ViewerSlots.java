package io.canvasmc.canvas.world.entities;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.Arrays;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;

/**
 * The players of one region by slot, with where they stand and how far they see, so that who is in range of an entity is
 * a bit per slot.
 *
 * @implNote A player is anchored where it stood last time it had moved more than {@link #SLACK} blocks. What a chunk works
 *     out from the anchors stays true while nobody moves past the slack, and {@link #movedSlot} names who did.
 */
public final class ViewerSlots {
    public static final double SLACK = 4.0;
    private static final int WORD_SHIFT = 6;
    private static final int MAX_MOVES = 4096;
    private static final int WHOLE_WORD_FROM = 12;

    private @Nullable ServerPlayer[] players = new ServerPlayer[0];
    private @Nullable Object[] sources = new Object[0];
    private double[] x = new double[0];
    private double[] y = new double[0];
    private double[] z = new double[0];
    private double[] anchorX = new double[0];
    private double[] anchorZ = new double[0];
    private double[] viewRange = new double[0];
    private double[] squaredViewRange = new double[0];
    private double[] reach = new double[0];
    private long[] spectators = new long[0];
    private long[] absent = new long[0];
    private long[] held = new long[0];
    private int used;
    private double maxReach;
    private double nextMaxReach;
    private final IntArrayList free = new IntArrayList();
    private final IntArrayList moves = new IntArrayList();
    private long firstMove;
    private Object era = new Object();

    /**
     * Gives the player a slot, absent until it is placed
     *
     * @param player
     *     the player
     *
     * @return the slot
     */
    public int add(final ServerPlayer player) {
        final int slot = this.free.isEmpty() ? this.used++ : this.free.popInt();
        if (slot == this.players.length) {
            this.grow(Math.max(Long.SIZE, slot << 1));
        }

        this.players[slot] = player;
        this.held[slot >>> WORD_SHIFT] |= 1L << slot;
        this.absent[slot >>> WORD_SHIFT] |= 1L << slot;
        this.viewRange[slot] = -1.0;
        this.move(slot, player.getX(), player.getY(), player.getZ());
        return slot;
    }

    private void grow(final int capacity) {
        this.players = Arrays.copyOf(this.players, capacity);
        this.sources = Arrays.copyOf(this.sources, capacity);
        this.x = Arrays.copyOf(this.x, capacity);
        this.y = Arrays.copyOf(this.y, capacity);
        this.z = Arrays.copyOf(this.z, capacity);
        this.anchorX = Arrays.copyOf(this.anchorX, capacity);
        this.anchorZ = Arrays.copyOf(this.anchorZ, capacity);
        this.viewRange = Arrays.copyOf(this.viewRange, capacity);
        this.squaredViewRange = Arrays.copyOf(this.squaredViewRange, capacity);
        this.reach = Arrays.copyOf(this.reach, capacity);
        this.spectators = Arrays.copyOf(this.spectators, capacity >>> WORD_SHIFT);
        this.absent = Arrays.copyOf(this.absent, capacity >>> WORD_SHIFT);
        this.held = Arrays.copyOf(this.held, capacity >>> WORD_SHIFT);
    }

    /**
     * Follows the slot's player to where it stands now
     *
     * @param slot
     *     the slot
     * @param x
     *     the x coordinate
     * @param y
     *     the y coordinate
     * @param z
     *     the z coordinate
     */
    public void move(final int slot, final double x, final double y, final double z) {
        this.x[slot] = x;
        this.y[slot] = y;
        this.z[slot] = z;
    }

    /**
     * Takes the player's slot back, ending the era
     *
     * @param slot
     *     the slot
     */
    public void remove(final int slot) {
        this.players[slot] = null;
        this.held[slot >>> WORD_SHIFT] &= ~(1L << slot);
        this.sources[slot] = null;
        this.absent[slot >>> WORD_SHIFT] |= 1L << slot;
        this.free.add(slot);
        this.era = new Object();
    }

    /**
     * Gets if the slot is the player's
     *
     * @param slot
     *     the slot
     * @param player
     *     the player
     *
     * @return {@code true} if the player holds the slot, {@code false} otherwise
     */
    public boolean holds(final int slot, final ServerPlayer player) {
        return slot >= 0 && slot < this.used && this.players[slot] == player;
    }

    /**
     * Starts placing every player
     */
    public void begin() {
        this.nextMaxReach = 0.0;
        if (this.moves.size() > MAX_MOVES) {
            this.firstMove += this.moves.size();
            this.moves.clear();
        }
    }

    /**
     * Places the slot's player
     *
     * @param slot
     *     the slot
     * @param viewRange
     *     how far the player sees, in blocks
     * @param present
     *     whether the player can be shown anything at all
     */
    public void place(final int slot, final double viewRange, final boolean present) {
        final ServerPlayer player = this.players[slot];
        final double playerX = player.getX();
        final double playerZ = player.getZ();
        this.reach[slot] = player.entityInteractionRange();
        this.nextMaxReach = Math.max(this.nextMaxReach, this.reach[slot]);
        set(this.absent, slot, !present);
        set(this.spectators, slot, player.isSpectator());

        final double dx = playerX - this.anchorX[slot];
        final double dz = playerZ - this.anchorZ[slot];
        if (viewRange != this.viewRange[slot] || !(dx * dx + dz * dz <= SLACK * SLACK)) {
            this.anchorX[slot] = playerX;
            this.anchorZ[slot] = playerZ;
            this.viewRange[slot] = viewRange;
            this.squaredViewRange[slot] = viewRange * viewRange;
            this.moves.add(slot);
        }
    }

    /**
     * Ends placing every player
     */
    public void end() {
        this.maxReach = this.nextMaxReach;
    }

    /**
     * Remembers what the slot's sent chunks were read from
     *
     * @param slot
     *     the slot
     * @param source
     *     the source
     *
     * @return {@code true} if the source is another one than before, {@code false} otherwise
     */
    public boolean source(final int slot, final @Nullable Object source) {
        if (this.sources[slot] == source) {
            return false;
        }

        this.sources[slot] = source;
        return true;
    }

    /**
     * Gets the token of the time since a slot was last taken back, during which a slot stands for one player
     *
     * @return the token
     */
    public Object era() {
        return this.era;
    }

    public int size() {
        return this.used;
    }

    public int words() {
        return this.absent.length;
    }

    public @Nullable ServerPlayer player(final int slot) {
        return this.players[slot];
    }

    public double maxReach() {
        return this.maxReach;
    }

    public long present(final int word) {
        return ~this.absent[word];
    }

    public long spectators(final int word) {
        return this.spectators[word];
    }

    public double anchorX(final int slot) {
        return this.anchorX[slot];
    }

    public double anchorZ(final int slot) {
        return this.anchorZ[slot];
    }

    public double viewRange(final int slot) {
        return this.viewRange[slot];
    }

    public long firstMove() {
        return this.firstMove;
    }

    public long nextMove() {
        return this.firstMove + this.moves.size();
    }

    public int movedSlot(final long move) {
        return this.moves.getInt((int) (move - this.firstMove));
    }

    /**
     * Gets if the slot's player is in range of a position
     *
     * @param slot
     *     the slot
     * @param x
     *     the x coordinate
     * @param y
     *     the y coordinate
     * @param z
     *     the z coordinate
     * @param range
     *     the horizontal range, in blocks
     * @param rangeY
     *     the vertical range, in blocks, positive infinity for none
     *
     * @return {@code true} if the player is in range and sees that far, {@code false} otherwise
     */
    public boolean inRange(final int slot, final double x, final double y, final double z, final double range, final double rangeY) {
        final double dx = this.x[slot] - x;
        final double dy = this.y[slot] - y;
        final double dz = this.z[slot] - z;
        final double visibleRange = Math.min(range, this.viewRange[slot]);
        return dx * dx + dz * dz <= visibleRange * visibleRange && dy * dy <= rangeY * rangeY;
    }

    /**
     * Gets which of a word's slots are in {@link #inRange range} of a position
     *
     * @param word
     *     the word
     * @param candidates
     *     the slots to look at
     * @param x
     *     the x coordinate
     * @param y
     *     the y coordinate
     * @param z
     *     the z coordinate
     * @param range
     *     the horizontal range, in blocks
     * @param rangeY
     *     the vertical range, in blocks, positive infinity for none
     *
     * @return the slots in range
     */
    public long inRange(final int word, final long candidates, final double x, final double y, final double z, final double range, final double rangeY) {
        final int first = word << WORD_SHIFT;
        long inRange = 0L;
        if (Long.bitCount(candidates) < WHOLE_WORD_FROM) {
            for (long left = candidates; left != 0L; left &= left - 1L) {
                if (this.inRange(first + Long.numberOfTrailingZeros(left), x, y, z, range, rangeY)) {
                    inRange |= Long.lowestOneBit(left);
                }
            }
            return inRange;
        }

        // no branches, whether a player is in range is a coin toss: the sign of what is left of a range is 1 past it
        final double squaredRange = range * range;
        final double squaredRangeY = rangeY * rangeY;
        for (int index = 0; index < Long.SIZE; ++index) {
            final double dx = this.x[first + index] - x;
            final double dy = this.y[first + index] - y;
            final double dz = this.z[first + index] - z;
            final double squaredDistance = dx * dx + dz * dz;
            final long past = Double.doubleToRawLongBits(squaredRange - squaredDistance)
                | Double.doubleToRawLongBits(this.squaredViewRange[first + index] - squaredDistance)
                | Double.doubleToRawLongBits(squaredRangeY - dy * dy);
            inRange |= (past >>> 63) << index;
        }
        return candidates & ~inRange;
    }

    /**
     * Marks everyone closer to a position than the range
     *
     * @param marked
     *     a word per slot to mark them in
     * @param x
     *     the x coordinate
     * @param y
     *     the y coordinate
     * @param z
     *     the z coordinate
     * @param range
     *     the range, in blocks
     */
    public void near(final long[] marked, final double x, final double y, final double z, final double range) {
        final double squaredRange = range * range;
        for (int slot = 0; slot < this.used; ++slot) {
            final double dx = this.x[slot] - x;
            final double dy = this.y[slot] - y;
            final double dz = this.z[slot] - z;
            marked[slot >>> WORD_SHIFT] |= (Double.doubleToRawLongBits(dx * dx + dy * dy + dz * dz - squaredRange) >>> 63) << slot;
        }
        for (int word = 0; word < marked.length; ++word) {
            marked[word] &= this.held[word];
        }
    }

    /**
     * Gets how far from its middle the slot's player is shown an entity it can only interact with
     *
     * @param slot
     *     the slot
     * @param width
     *     the entity's width
     * @param margin
     *     how much earlier the entity is shown than it can be reached, in blocks
     *
     * @return the range, in blocks
     */
    public double interactionRange(final int slot, final double width, final double margin) {
        return this.reach[slot] + width + margin;
    }

    static void set(final long[] words, final int slot, final boolean value) {
        final long bit = 1L << slot;
        if (value) {
            words[slot >>> WORD_SHIFT] |= bit;
        } else {
            words[slot >>> WORD_SHIFT] &= ~bit;
        }
    }
}
