package io.canvasmc.canvas.world.ticks;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import java.util.AbstractList;
import java.util.Arrays;
import java.util.List;
import java.util.RandomAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.world.ticks.SavedTick;
import net.minecraft.world.ticks.TickPriority;
import org.jspecify.annotations.Nullable;

/**
 * The ticks a chunk waits with until it ticks, in eight bytes each, as the chunks far from everyone never get to them.
 *
 * @implNote A tick is its delay, the index of its type, its priority and where it is in the chunk, from the highest bit to
 *     the lowest. Can't be changed but by {@link #offer}.
 */
public final class PackedTicks<T> extends AbstractList<SavedTick<T>> implements RandomAccess {
    private static final TickPriority[] PRIORITIES = TickPriority.values();
    private static final int PRIORITY_SHIFT = 20;
    private static final int TYPE_SHIFT = 23;
    private static final int MOST_TYPES = 1 << Integer.SIZE - TYPE_SHIFT;
    private static final int WHERE_AND_TYPE = -1 << TYPE_SHIFT | (1 << PRIORITY_SHIFT) - 1;
    private static final int MOST_SEARCHED = 32; // one after the other

    private final int chunkX;
    private final int chunkZ;
    private Object[] types = new Object[1];
    private int typeCount;
    private long[] ticks;
    private int size;
    private @Nullable IntOpenHashSet present; // once there are many

    /**
     * Creates a list for the ticks of a chunk
     *
     * @param pos
     *     any position in the chunk
     * @param capacity
     *     the number of ticks expected
     */
    public PackedTicks(final BlockPos pos, final int capacity) {
        this.chunkX = pos.getX() >> 4;
        this.chunkZ = pos.getZ() >> 4;
        this.ticks = new long[capacity];
    }

    private PackedTicks(final PackedTicks<T> source) {
        this.chunkX = source.chunkX;
        this.chunkZ = source.chunkZ;
        this.types = source.types.clone();
        this.typeCount = source.typeCount;
        this.ticks = Arrays.copyOf(source.ticks, source.size);
        this.size = source.size;
    }

    /**
     * Packs a list of ticks nobody changes anymore
     *
     * @param ticks
     *     the ticks
     * @param <T>
     *     what ticks, blocks or fluids
     *
     * @return the same ticks in the same order, packed if they can be
     */
    public static <T> List<SavedTick<T>> of(final List<SavedTick<T>> ticks) {
        if (ticks.isEmpty() || ticks instanceof PackedTicks<T>) {
            return ticks;
        }

        final PackedTicks<T> packed = new PackedTicks<>(ticks.getFirst().pos(), ticks.size());
        for (final SavedTick<T> tick : ticks) {
            if (!packed.offer(tick)) {
                return ticks;
            }
        }
        return packed;
    }

    /**
     * Copies the ticks there are now
     *
     * @return the copy
     */
    public PackedTicks<T> copy() {
        return new PackedTicks<>(this);
    }

    private boolean contains(final BlockPos pos) {
        return pos.getX() >> 4 == this.chunkX && pos.getZ() >> 4 == this.chunkZ && pos.getY() << 20 >> 20 == pos.getY();
    }

    private static int where(final BlockPos pos) {
        return (pos.getX() & 15) << 16 | (pos.getY() & 4095) << 4 | pos.getZ() & 15;
    }

    private int typeIndex(final Object type) {
        for (int index = 0; index < this.typeCount; ++index) {
            if (this.types[index] == type) {
                return index;
            }
        }
        return -1;
    }

    /**
     * Adds a tick, if it is one of the chunk and can be packed
     *
     * @param tick
     *     the tick
     *
     * @return whether it was added
     */
    public boolean offer(final SavedTick<T> tick) {
        if (!this.contains(tick.pos())) {
            return false;
        }

        int type = this.typeIndex(tick.type());
        if (type == -1) {
            if (this.typeCount == MOST_TYPES) {
                return false;
            }
            if (this.typeCount == this.types.length) {
                this.types = Arrays.copyOf(this.types, this.typeCount << 1);
            }
            type = this.typeCount++;
            this.types[type] = tick.type();
        }
        if (this.size == this.ticks.length) {
            this.ticks = Arrays.copyOf(this.ticks, Math.max(4, this.size + (this.size >> 1)));
        }

        final int low = type << TYPE_SHIFT | tick.priority().ordinal() << PRIORITY_SHIFT | where(tick.pos());
        this.ticks[this.size++] = (long) tick.delay() << Integer.SIZE | low & 0xFFFFFFFFL;
        if (this.present != null) {
            this.present.add(low & WHERE_AND_TYPE);
        }
        return true;
    }

    /**
     * Checks whether there is a tick of a type somewhere
     *
     * @param type
     *     the type
     * @param pos
     *     where
     *
     * @return whether there is one
     */
    public boolean has(final T type, final BlockPos pos) {
        final int typeIndex = this.typeIndex(type);
        if (typeIndex == -1 || !this.contains(pos)) {
            return false;
        }

        final int sought = typeIndex << TYPE_SHIFT | where(pos);
        if (this.size <= MOST_SEARCHED) {
            for (int index = 0; index < this.size; ++index) {
                if (((int) this.ticks[index] & WHERE_AND_TYPE) == sought) {
                    return true;
                }
            }
            return false;
        }

        if (this.present == null) {
            this.present = new IntOpenHashSet(this.size);
            for (int index = 0; index < this.size; ++index) {
                this.present.add((int) this.ticks[index] & WHERE_AND_TYPE);
            }
        }
        return this.present.contains(sought);
    }

    /**
     * Gives back what is only of use while ticks are added
     */
    public void trim() {
        this.present = null;
        if (this.size != this.ticks.length) {
            this.ticks = Arrays.copyOf(this.ticks, this.size);
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public SavedTick<T> get(final int index) {
        if (index >= this.size) {
            throw new IndexOutOfBoundsException(index);
        }

        final long tick = this.ticks[index];
        final int low = (int) tick;
        final BlockPos pos = new BlockPos(this.chunkX << 4 | low >> 16 & 15, low << 16 >> 20, this.chunkZ << 4 | low & 15);
        return new SavedTick<>((T) this.types[low >>> TYPE_SHIFT], pos, (int) (tick >> Integer.SIZE), PRIORITIES[low >> PRIORITY_SHIFT & 7]);
    }

    @Override
    public int size() {
        return this.size;
    }
}
