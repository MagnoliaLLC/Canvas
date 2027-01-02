package io.canvasmc.canvas.world.entities;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.Arrays;
import org.jspecify.annotations.Nullable;

/**
 * Which chunks the players of a region are near for each of a number of distances, by {@link ViewerSlots} slot
 *
 * @implNote The chunks near a player form a square, so it is near one if it is near the line of chunks with the same x and
 *     the line with the same z. Who crosses into the next chunk leaves a line behind it and reaches one ahead of it, however
 *     many chunks there are along them.
 */
public final class NearbyAreas {
    private static final int WORD_SHIFT = 6;

    /**
     * What the distance of a player is that isn't near anything
     */
    public static final int NOWHERE = -1;

    private final int distances;
    private final Int2ObjectOpenHashMap<Line> byX = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectOpenHashMap<Line> byZ = new Int2ObjectOpenHashMap<>();
    private int[] centerX = new int[0];
    private int[] centerZ = new int[0];
    private int[] reach = new int[0]; // by slot and distance

    public NearbyAreas(final int distances) {
        this.distances = distances;
    }

    /**
     * Gets how far from the chunk it is in the slot's player is near chunks
     *
     * @param slot
     *     the slot
     * @param distance
     *     the distance
     *
     * @return how many chunks each way, or {@link #NOWHERE}
     */
    public int reach(final int slot, final int distance) {
        final int index = slot * this.distances + distance;
        return index < this.reach.length ? this.reach[index] : NOWHERE;
    }

    public int centerX(final int slot) {
        return slot < this.centerX.length ? this.centerX[slot] : 0;
    }

    public int centerZ(final int slot) {
        return slot < this.centerZ.length ? this.centerZ[slot] : 0;
    }

    /**
     * Moves the slot's player
     *
     * @param slot
     *     the slot
     * @param chunkX
     *     the x coordinate of the chunk it is in
     * @param chunkZ
     *     the z coordinate of the chunk it is in
     * @param reach
     *     how many chunks each way it is near for each distance, or {@link #NOWHERE}
     */
    public void place(final int slot, final int chunkX, final int chunkZ, final int... reach) {
        if (slot >= this.centerX.length) {
            this.grow(Math.max(Long.SIZE, slot << 1));
        }

        final int fromX = this.centerX[slot];
        final int fromZ = this.centerZ[slot];
        final int first = slot * this.distances;
        for (int distance = 0; distance < this.distances; ++distance) {
            final int before = this.reach[first + distance];
            final int after = reach[distance];
            this.move(this.byX, slot, distance, fromX, before, chunkX, after);
            this.move(this.byZ, slot, distance, fromZ, before, chunkZ, after);
            this.reach[first + distance] = after;
        }
        this.centerX[slot] = chunkX;
        this.centerZ[slot] = chunkZ;
    }

    private void grow(final int slots) {
        final int filled = this.reach.length;
        this.centerX = Arrays.copyOf(this.centerX, slots);
        this.centerZ = Arrays.copyOf(this.centerZ, slots);
        this.reach = Arrays.copyOf(this.reach, slots * this.distances);
        Arrays.fill(this.reach, filled, this.reach.length, NOWHERE);
    }

    private void move(final Int2ObjectOpenHashMap<Line> lines, final int slot, final int distance, final int from, final int before, final int to, final int after) {
        if (from == to && before == after) {
            return;
        }

        if (after != NOWHERE) {
            if (before == NOWHERE) {
                this.arrive(lines, slot, distance, to - after, to + after);
            } else {
                this.arrive(lines, slot, distance, to - after, Math.min(to + after, from - before - 1));
                this.arrive(lines, slot, distance, Math.max(to - after, from + before + 1), to + after);
            }
        }
        if (before != NOWHERE) {
            if (after == NOWHERE) {
                leave(lines, slot, distance, from - before, from + before);
            } else {
                leave(lines, slot, distance, from - before, Math.min(from + before, to - after - 1));
                leave(lines, slot, distance, Math.max(from - before, to + after + 1), from + before);
            }
        }
    }

    private void arrive(final Int2ObjectOpenHashMap<Line> lines, final int slot, final int distance, final int from, final int to) {
        for (int at = from; at <= to; ++at) {
            Line line = lines.get(at);
            if (line == null) {
                lines.put(at, line = new Line(this.distances));
            }
            line.add(distance, slot);
        }
    }

    private static void leave(final Int2ObjectOpenHashMap<Line> lines, final int slot, final int distance, final int from, final int to) {
        for (int at = from; at <= to; ++at) {
            if (lines.get(at).remove(distance, slot)) {
                lines.remove(at);
            }
        }
    }

    /**
     * Goes over the chunks of an area that aren't in another one
     *
     * @param chunkX
     *     the x coordinate of the chunk in the middle
     * @param chunkZ
     *     the z coordinate of the chunk in the middle
     * @param reach
     *     how many chunks the area goes each way, or {@link #NOWHERE}
     * @param otherX
     *     the x coordinate of the chunk in the middle of the other one
     * @param otherZ
     *     the z coordinate of the chunk in the middle of the other one
     * @param otherReach
     *     how many chunks the other one goes each way, or {@link #NOWHERE}
     * @param action
     *     what to do for each
     */
    public static void forOnly(final int chunkX, final int chunkZ, final int reach, final int otherX, final int otherZ, final int otherReach, final ChunkAction action) {
        for (int x = chunkX - reach; x <= chunkX + reach; ++x) {
            final boolean apart = Math.abs(x - otherX) > otherReach;
            for (int z = chunkZ - reach; z <= chunkZ + reach; ++z) {
                if (!apart && Math.abs(z - otherZ) <= otherReach) {
                    z = otherZ + otherReach; // goes on past it
                } else {
                    action.accept(x, z);
                }
            }
        }
    }

    /**
     * Gets if somebody is near a chunk
     *
     * @param distance
     *     the distance
     * @param chunkX
     *     the chunk's x coordinate
     * @param chunkZ
     *     the chunk's z coordinate
     * @param except
     *     the slot of a player who doesn't count, or {@code -1}
     *
     * @return {@code true} if somebody is, {@code false} otherwise
     */
    public boolean isAnyoneNear(final int distance, final int chunkX, final int chunkZ, final int except) {
        final Line x = this.byX.get(chunkX);
        final Line z = this.byZ.get(chunkZ);
        if (x == null || z == null) {
            return false;
        }

        final long[] nearX = x.near(distance);
        final long[] nearZ = z.near(distance);
        for (int word = 0, words = Math.min(nearX.length, nearZ.length); word < words; ++word) {
            final long near = nearX[word] & nearZ[word];
            if (near != 0L && (word != except >> WORD_SHIFT || (near & ~(1L << except)) != 0L)) {
                return true;
            }
        }
        return false;
    }

    @Nullable Line alongX(final int chunkX) {
        return this.byX.get(chunkX);
    }

    @Nullable Line alongZ(final int chunkZ) {
        return this.byZ.get(chunkZ);
    }

    /**
     * What is done for a chunk
     */
    @FunctionalInterface
    public interface ChunkAction {
        void accept(int chunkX, int chunkZ);
    }

    /**
     * Who is near some chunk of a line of chunks, kept for as long as anybody is
     */
    static final class Line {
        private final long[][] near; // by distance, in arrays that are only replaced as a helper may read them
        private final int[] changes;
        private int filled;

        private Line(final int distances) {
            this.near = new long[distances][1];
            this.changes = new int[distances];
        }

        private void add(final int distance, final int slot) {
            long[] near = this.near[distance];
            final int word = slot >>> WORD_SHIFT;
            if (word >= near.length) {
                this.near[distance] = near = Arrays.copyOf(near, Math.max(word + 1, near.length << 1));
            }
            near[word] |= 1L << slot;
            ++this.changes[distance];
            ++this.filled;
        }

        private boolean remove(final int distance, final int slot) {
            this.near[distance][slot >>> WORD_SHIFT] &= ~(1L << slot);
            ++this.changes[distance];
            return --this.filled == 0;
        }

        long[] near(final int distance) {
            return this.near[distance];
        }

        int changes(final int distance) {
            return this.changes[distance];
        }
    }
}
