package io.canvasmc.canvas.world.entities;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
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
    private static final int NO_VIEW = Integer.MIN_VALUE >> 1;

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
    private int[] chunkX = new int[0];
    private int[] chunkZ = new int[0];
    private long[] strayed = new long[0];
    private int[] viewedX = new int[0];
    private int[] viewedZ = new int[0];
    private int[] viewedDistance = new int[0];
    private final ViewerChanges scratch = new ViewerChanges();
    private int used;
    private int joins;
    private double maxReach;
    private double nextMaxReach;
    private final IntArrayList free = new IntArrayList();
    private final IntArrayList moves = new IntArrayList();
    private long firstMove;
    private Object era = new Object();
    private int forgotten = -1;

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

        ++this.joins;
        this.players[slot] = player;
        this.held[slot >>> WORD_SHIFT] |= 1L << slot;
        this.absent[slot >>> WORD_SHIFT] |= 1L << slot;
        this.viewRange[slot] = -1.0;
        this.viewedDistance[slot] = NO_VIEW;
        this.move(slot, player.getX(), player.getY(), player.getZ());
        return slot;
    }

    /**
     * Gets how often a player was given a slot, to tell if the slots still have the players they had
     *
     * @return how often
     */
    public int joins() {
        return this.joins;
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
        this.chunkX = Arrays.copyOf(this.chunkX, capacity);
        this.chunkZ = Arrays.copyOf(this.chunkZ, capacity);
        this.strayed = Arrays.copyOf(this.strayed, capacity >>> WORD_SHIFT);
        this.viewedX = Arrays.copyOf(this.viewedX, capacity);
        this.viewedZ = Arrays.copyOf(this.viewedZ, capacity);
        this.viewedDistance = Arrays.copyOf(this.viewedDistance, capacity);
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
        this.findStray(slot);
    }

    /**
     * Records which chunk the slot's player is counted as near to things from, which it may have left since
     *
     * @param slot
     *     the slot
     * @param chunkX
     *     the chunk's x coordinate
     * @param chunkZ
     *     the chunk's z coordinate
     */
    public void count(final int slot, final int chunkX, final int chunkZ) {
        this.chunkX[slot] = chunkX;
        this.chunkZ[slot] = chunkZ;
        this.findStray(slot);
    }

    /**
     * Records which chunks the slot's player views
     *
     * @param slot
     *     the slot
     * @param chunkX
     *     the x coordinate of the chunk in the middle
     * @param chunkZ
     *     the z coordinate of the chunk in the middle
     * @param distance
     *     how many chunks it views each way
     */
    public void view(final int slot, final int chunkX, final int chunkZ, final int distance) {
        this.viewedX[slot] = chunkX;
        this.viewedZ[slot] = chunkZ;
        this.viewedDistance[slot] = distance;
    }

    /**
     * Gets if a chunk is one the slot's player views or right past them
     *
     * @param slot
     *     the slot
     * @param chunkX
     *     the chunk's x coordinate
     * @param chunkZ
     *     the chunk's z coordinate
     * @param past
     *     how many chunks past them count
     *
     * @return {@code true} if it is, {@code false} otherwise or if the slot is free
     */
    public boolean views(final int slot, final int chunkX, final int chunkZ, final int past) {
        return Math.max(Math.abs(this.viewedX[slot] - chunkX), Math.abs(this.viewedZ[slot] - chunkZ)) <= this.viewedDistance[slot] + past && this.players[slot] != null;
    }

    private void findStray(final int slot) {
        set(this.strayed, slot, Mth.floor(this.x[slot]) >> 4 != this.chunkX[slot] || Mth.floor(this.z[slot]) >> 4 != this.chunkZ[slot]);
    }

    /**
     * Records that nothing shows the slot's player as a viewer anymore, so that taking its slot back next doesn't end the
     * era
     *
     * @param slot
     *     the slot
     */
    public void forget(final int slot) {
        this.forgotten = slot;
    }

    /**
     * Takes the player's slot back, ending the era unless the player was {@link #forget forgotten} first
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
        if (slot != this.forgotten) {
            this.era = new Object();
        }
        this.forgotten = -1;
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
        this.forgotten = -1;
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
     * @param reach
     *     how far the player can interact with entities, in blocks
     * @param present
     *     whether the player can be shown anything at all
     */
    public void place(final int slot, final double viewRange, final double reach, final boolean present) {
        final ServerPlayer player = this.players[slot];
        final double playerX = player.getX();
        final double playerZ = player.getZ();
        this.reach[slot] = reach;
        this.nextMaxReach = Math.max(this.nextMaxReach, reach);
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
     * Gets the token of the time in which a slot something still remembers stands for one player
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
        return this.inRange(word, candidates, x, y, z, range, rangeY, this.scratch);
    }

    /**
     * Gets which of a word's slots are in {@link #inRange range} of a position, on any thread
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
     * @param changes
     *     the changes the thread writes
     *
     * @return the slots in range
     */
    public long inRange(final int word, final long candidates, final double x, final double y, final double z, final double range, final double rangeY, final ViewerChanges changes) {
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

        // no branches, whether a player is in range is a coin toss: what is left of its shortest range is negative past it
        final double squaredRange = range * range;
        final double squaredRangeY = rangeY * rangeY;
        final double[] left = changes.scratch();
        for (int index = 0; index < Long.SIZE; ++index) {
            final double dx = this.x[first + index] - x;
            final double dy = this.y[first + index] - y;
            final double dz = this.z[first + index] - z;
            left[index] = Math.min(Math.min(squaredRange, this.squaredViewRange[first + index]) - (dx * dx + dz * dz), squaredRangeY - dy * dy);
        }
        for (int index = 0; index < Long.SIZE; ++index) {
            inRange |= (Double.doubleToRawLongBits(left[index]) >>> 63) << index;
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
     * Marks everyone closer to a position than the range among those counted near it
     *
     * @param marked
     *     a word per slot to mark them in
     * @param near
     *     who is near the position's chunk, or {@code null} if nobody is
     * @param distance
     *     the distance they are near by, no shorter than the range
     * @param x
     *     the x coordinate
     * @param y
     *     the y coordinate
     * @param z
     *     the z coordinate
     * @param range
     *     the range, in blocks
     */
    public void near(final long[] marked, final @Nullable NearbySlots near, final int distance, final double x, final double y, final double z, final double range) {
        final double squaredRange = range * range;
        for (int word = 0; word < marked.length; ++word) {
            for (long left = this.counted(near, distance, word); left != 0L; left &= left - 1L) {
                if (this.squaredDistance((word << WORD_SHIFT) + Long.numberOfTrailingZeros(left), x, y, z) < squaredRange) {
                    marked[word] |= Long.lowestOneBit(left);
                }
            }
        }
    }

    /**
     * Gets the closest player to a position
     *
     * @param near
     *     who is near the position's chunk, or {@code null} if nobody is
     * @param distance
     *     the distance they are near by
     * @param close
     *     how far away somebody who isn't near by that distance is at least, in blocks
     * @param x
     *     the x coordinate
     * @param y
     *     the y coordinate
     * @param z
     *     the z coordinate
     * @param range
     *     how close the player has to be, in blocks
     * @param test
     *     whether a player counts, asked only about one closer than every other that does, or {@code null} if each does
     *
     * @return the player, or {@code null} if none that close counts
     */
    public @Nullable ServerPlayer nearest(final @Nullable NearbySlots near, final int distance, final double close, final double x, final double y, final double z, final double range, final @Nullable Predicate<? super ServerPlayer> test) {
        if (test == null) {
            return this.nearestOf(near, distance, close, x, y, z, range, null);
        }

        // the closest of all passes nearly every time, so nobody else has to be asked
        final ServerPlayer closest = this.nearestOf(near, distance, close, x, y, z, range, null);
        return closest == null || test.test(closest) ? closest : this.nearestOf(near, distance, close, x, y, z, range, test);
    }

    private @Nullable ServerPlayer nearestOf(final @Nullable NearbySlots near, final int distance, final double close, final double x, final double y, final double z, final double range, final @Nullable Predicate<? super ServerPlayer> test) {
        double best = Math.min(range * range, close * close);
        ServerPlayer nearest = null;
        for (int word = 0; word < this.held.length; ++word) {
            for (long left = this.counted(near, distance, word); left != 0L; left &= left - 1L) {
                final int slot = (word << WORD_SHIFT) + Long.numberOfTrailingZeros(left);
                final double squaredDistance = this.squaredDistance(slot, x, y, z);
                if (squaredDistance < best && (test == null || test.test(this.players[slot]))) {
                    best = squaredDistance;
                    nearest = this.players[slot];
                }
            }
        }
        if (nearest != null || range <= close) {
            return nearest;
        }

        best = range * range;
        for (int slot = 0; slot < this.used; ++slot) {
            final double squaredDistance = this.squaredDistance(slot, x, y, z);
            if (squaredDistance < best && this.players[slot] != null && (test == null || test.test(this.players[slot]))) {
                best = squaredDistance;
                nearest = this.players[slot];
            }
        }
        return nearest;
    }

    /**
     * Gets if anybody the test passes is closer to a position than the range, whoever is found first will do
     *
     * @param near
     *     who is near the position's chunk, or {@code null} if nobody is
     * @param distance
     *     the distance they are near by
     * @param close
     *     how far away somebody who isn't near by that distance is at least, in blocks
     * @param x
     *     the x coordinate
     * @param y
     *     the y coordinate
     * @param z
     *     the z coordinate
     * @param range
     *     the range, in blocks
     * @param test
     *     the test
     *
     * @return {@code true} if anybody is, {@code false} otherwise
     */
    public boolean anyWithin(final @Nullable NearbySlots near, final int distance, final double close, final double x, final double y, final double z, final double range, final Predicate<? super ServerPlayer> test) {
        final double squaredRange = range * range;
        for (int word = 0; word < this.held.length; ++word) {
            for (long left = this.counted(near, distance, word); left != 0L; left &= left - 1L) {
                final int slot = (word << WORD_SHIFT) + Long.numberOfTrailingZeros(left);
                if (this.squaredDistance(slot, x, y, z) < squaredRange && test.test(this.players[slot])) {
                    return true;
                }
            }
        }
        if (range <= close) {
            return false;
        }

        for (int slot = 0; slot < this.used; ++slot) {
            if (this.squaredDistance(slot, x, y, z) < squaredRange && this.players[slot] != null && test.test(this.players[slot])) {
                return true;
            }
        }
        return false;
    }

    /**
     * Collects everyone closer to a position than the range
     *
     * @param near
     *     who is near the position's chunk, or {@code null} if nobody is
     * @param distance
     *     the distance they are near by
     * @param close
     *     how far away somebody who isn't near by that distance is at least, in blocks
     * @param x
     *     the x coordinate
     * @param y
     *     the y coordinate
     * @param z
     *     the z coordinate
     * @param range
     *     the range, in blocks
     *
     * @return the players, in no order
     */
    public List<ServerPlayer> within(final @Nullable NearbySlots near, final int distance, final double close, final double x, final double y, final double z, final double range) {
        final List<ServerPlayer> within = new ArrayList<>();
        final double squaredRange = range * range;
        for (int word = 0; word < this.held.length; ++word) {
            for (long left = range <= close ? this.counted(near, distance, word) : this.held[word]; left != 0L; left &= left - 1L) {
                final int slot = (word << WORD_SHIFT) + Long.numberOfTrailingZeros(left);
                if (this.squaredDistance(slot, x, y, z) < squaredRange) {
                    within.add(this.players[slot]);
                }
            }
        }
        return within;
    }

    // whoever left the chunk they are counted as near to things from may be near anything
    private long counted(final @Nullable NearbySlots near, final int distance, final int word) {
        return ((near == null ? 0L : near.word(distance, word)) | this.strayed[word]) & this.held[word];
    }

    private double squaredDistance(final int slot, final double x, final double y, final double z) {
        final double dx = this.x[slot] - x;
        final double dy = this.y[slot] - y;
        final double dz = this.z[slot] - z;
        return dx * dx + dy * dy + dz * dz;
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
