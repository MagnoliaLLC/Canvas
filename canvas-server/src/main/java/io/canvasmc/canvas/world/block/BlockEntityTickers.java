package io.canvasmc.canvas.world.block;

import java.util.Arrays;
import java.util.Iterator;
import java.util.NoSuchElementException;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk.RebindableTickingBlockEntityWrapper;
import org.jspecify.annotations.Nullable;

/**
 * The block entity tickers of a region, in the order they tick.
 * <p>
 * A ticker that can do nothing until something changes is parked: it keeps its place, but a tick passes over it
 * without reading it, 64 at a time, until it is woken. Only used by the thread that owns the region.
 */
public final class BlockEntityTickers implements Iterable<TickingBlockEntity> {

    private static final int COMPACT_THRESHOLD = 64;

    private @Nullable TickingBlockEntity[] tickers = new TickingBlockEntity[64];
    private long[] awake = new long[1];
    private int size; // includes empty slots
    private int emptySlots;

    public void add(final TickingBlockEntity ticker) {
        final int index = this.size;
        if (index == this.tickers.length) {
            this.tickers = Arrays.copyOf(this.tickers, index << 1);
            this.awake = Arrays.copyOf(this.awake, this.awake.length << 1);
        }

        this.place(index, ticker);
        this.awake[index >> 6] |= 1L << index;
        this.size = index + 1;
    }

    private void place(final int index, final TickingBlockEntity ticker) {
        this.tickers[index] = ticker;
        if (ticker instanceof RebindableTickingBlockEntityWrapper wrapper) {
            wrapper.canvas$tickers = this;
            wrapper.canvas$tickerIndex = index;
        }
    }

    /**
     * Returns the index of the first awake ticker at or after the given index, or -1 if there is none.
     */
    public int nextAwake(final int from) {
        final int size = this.size;
        if (from >= size) {
            return -1;
        }

        final long[] awake = this.awake;
        final int lastWord = (size - 1) >> 6;
        int word = from >> 6;
        long bits = awake[word] & (-1L << from);
        while (bits == 0L) {
            if (++word > lastWord) {
                return -1;
            }
            bits = awake[word];
        }
        return (word << 6) | Long.numberOfTrailingZeros(bits);
    }

    public TickingBlockEntity get(final int index) {
        return this.tickers[index];
    }

    /**
     * Returns whether the ticker can tick now, and parks it if it can't until it is woken.
     */
    public boolean canTick(final int index) {
        final TickingBlockEntity ticker = this.tickers[index];
        if (!(ticker instanceof RebindableTickingBlockEntityWrapper wrapper)) {
            return ticker.getPos() != null; // nothing would wake it
        }
        if (wrapper.canvas$canTick()) {
            return true;
        }
        this.park(index);
        return false;
    }

    private void park(final int index) {
        this.awake[index >> 6] &= ~(1L << index);
    }

    public void wake(final int index) {
        this.awake[index >> 6] |= 1L << index;
    }

    public void remove(final int index) {
        if (this.tickers[index] instanceof RebindableTickingBlockEntityWrapper wrapper && wrapper.canvas$tickers == this) {
            wrapper.canvas$tickers = null;
        }
        this.tickers[index] = null;
        this.park(index);
        ++this.emptySlots;
    }

    /**
     * Drops empty slots, once there are enough of them to be worth moving the tickers behind them.
     */
    public void compact() {
        while (this.size > 0 && this.tickers[this.size - 1] == null) {
            --this.size;
            --this.emptySlots;
        }
        if (this.emptySlots <= COMPACT_THRESHOLD || this.emptySlots <= this.size >> 2) {
            return;
        }

        int to = 0;
        for (int from = 0; from < this.size; ++from) {
            final TickingBlockEntity ticker = this.tickers[from];
            if (ticker == null) {
                continue;
            }
            if (to != from) {
                this.tickers[from] = null;
                this.place(to, ticker);
                if ((this.awake[from >> 6] & (1L << from)) != 0L) {
                    this.wake(to);
                } else {
                    this.park(to);
                }
                this.park(from);
            }
            ++to;
        }
        this.size = to;
        this.emptySlots = 0;
    }

    @Override
    public Iterator<TickingBlockEntity> iterator() {
        return new Iterator<>() {
            private int next = this.skipEmpty(0);

            private int skipEmpty(int index) {
                while (index < BlockEntityTickers.this.size && BlockEntityTickers.this.tickers[index] == null) {
                    ++index;
                }
                return index;
            }

            @Override
            public boolean hasNext() {
                return this.next < BlockEntityTickers.this.size;
            }

            @Override
            public TickingBlockEntity next() {
                if (!this.hasNext()) {
                    throw new NoSuchElementException();
                }
                final TickingBlockEntity ticker = BlockEntityTickers.this.tickers[this.next];
                this.next = this.skipEmpty(this.next + 1);
                return ticker;
            }
        };
    }
}
