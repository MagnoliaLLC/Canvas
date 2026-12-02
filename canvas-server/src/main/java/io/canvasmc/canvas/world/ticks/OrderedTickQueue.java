package io.canvasmc.canvas.world.ticks;

import java.util.AbstractQueue;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.function.Predicate;
import net.minecraft.world.ticks.ScheduledTick;
import org.jspecify.annotations.Nullable;

/**
 * The ticks of one chunk that share a trigger tick and priority, drained by sub tick order. Ticks are almost always
 * offered in sub tick order, so they are appended and only sorted when one arrives out of order.
 * <p>
 * Original code from Lithium (https://github.com/CaffeineMC/lithium), by 2No2Name, licensed under LGPL-3.0-only
 * (https://www.gnu.org/licenses/lgpl-3.0.html).
 * <p>
 * <a
 * href="https://github.com/CaffeineMC/lithium/blob/dbef5b3c5ccf65acab8dd47dab8ecbd535a7f4ae/common/src/main/java/net/caffeinemc/mods/lithium/common/world/scheduler/OrderedTickQueue.java">Link
 * to file</a>
 *
 * @author 2No2Name
 */
public final class OrderedTickQueue<T> extends AbstractQueue<ScheduledTick<T>> {

    private static final int INITIAL_CAPACITY = 16;
    private static final Comparator<ScheduledTick<?>> COMPARATOR = Comparator.comparingLong(ScheduledTick::subTickOrder);

    private ScheduledTick<T>[] arr;
    private int lastIndexExclusive;
    private int firstIndex;
    private long maxSeenSubTickOrder;
    private boolean isSorted;
    private @Nullable ScheduledTick<T> unsortedPeekResult;

    public OrderedTickQueue() {
        this.arr = (ScheduledTick<T>[])new ScheduledTick[INITIAL_CAPACITY];
        this.initEmpty();
    }

    @Override
    public void clear() {
        Arrays.fill(this.arr, null);
        this.initEmpty();
    }

    private void initEmpty() {
        this.lastIndexExclusive = 0;
        this.firstIndex = 0;
        this.maxSeenSubTickOrder = Long.MIN_VALUE;
        this.isSorted = true;
        this.unsortedPeekResult = null;
    }

    @Override
    public Iterator<ScheduledTick<T>> iterator() {
        if (this.isEmpty()) {
            return Collections.emptyIterator();
        }

        this.sort();
        return new Iterator<>() {
            private int nextIndex = OrderedTickQueue.this.firstIndex;

            @Override
            public boolean hasNext() {
                return this.nextIndex < OrderedTickQueue.this.lastIndexExclusive;
            }

            @Override
            public ScheduledTick<T> next() {
                if (!this.hasNext()) {
                    throw new NoSuchElementException();
                }

                return OrderedTickQueue.this.arr[this.nextIndex++];
            }
        };
    }

    @Override
    public @Nullable ScheduledTick<T> poll() {
        if (this.isEmpty()) {
            return null;
        }

        this.sort();
        final int polledIndex = this.firstIndex++;
        final ScheduledTick<T> tick = this.arr[polledIndex];
        this.arr[polledIndex] = null;
        return tick;
    }

    @Override
    public @Nullable ScheduledTick<T> peek() {
        if (!this.isSorted) {
            return this.unsortedPeekResult;
        }

        return this.lastIndexExclusive > this.firstIndex ? this.arr[this.firstIndex] : null;
    }

    @Override
    public boolean offer(final ScheduledTick<T> tick) {
        if (this.lastIndexExclusive >= this.arr.length) {
            if (this.firstIndex > 0) {
                this.compact();
            } else {
                this.arr = copyArray(this.arr, this.arr.length * 2);
            }
        }

        if (tick.subTickOrder() > this.maxSeenSubTickOrder) {
            this.maxSeenSubTickOrder = tick.subTickOrder();
        } else {
            // out of order, sort on the next poll instead of on every insertion
            if (this.isSorted) {
                this.unsortedPeekResult = this.isEmpty() ? null : this.arr[this.firstIndex];
                this.isSorted = false;
            }

            if (this.unsortedPeekResult == null || tick.subTickOrder() < this.unsortedPeekResult.subTickOrder()) {
                this.unsortedPeekResult = tick;
            }
        }

        this.arr[this.lastIndexExclusive++] = tick;
        return true;
    }

    @Override
    public int size() {
        return this.lastIndexExclusive - this.firstIndex;
    }

    @Override
    public boolean isEmpty() {
        return this.lastIndexExclusive <= this.firstIndex;
    }

    private void compact() {
        final int size = this.size();
        if (this.firstIndex != 0 || this.lastIndexExclusive != size) {
            System.arraycopy(this.arr, this.firstIndex, this.arr, 0, size);
            Arrays.fill(this.arr, size, this.arr.length, null);
            this.firstIndex = 0;
            this.lastIndexExclusive = size;
        } else if (this.arr.length > INITIAL_CAPACITY && size < this.arr.length / 2) {
            this.arr = copyArray(this.arr, size);
        } else {
            Arrays.fill(this.arr, size, this.arr.length, null);
        }

        if (this.isEmpty()) {
            this.initEmpty();
        }
    }

    private void sort() {
        if (this.isSorted) {
            return;
        }

        Arrays.sort(this.arr, this.firstIndex, this.lastIndexExclusive, COMPARATOR);
        this.maxSeenSubTickOrder = this.isEmpty() ? Long.MIN_VALUE : this.arr[this.lastIndexExclusive - 1].subTickOrder();
        this.isSorted = true;
        this.unsortedPeekResult = null;
    }

    @Override
    public boolean removeIf(final Predicate<? super ScheduledTick<T>> filter) {
        final int size = this.size();
        int src = this.firstIndex;
        int dst = 0;
        ScheduledTick<T> minTick = null;

        try {
            while (src < this.lastIndexExclusive) {
                final ScheduledTick<T> tick = this.arr[src];
                if (!filter.test(tick)) {
                    if (!this.isSorted && (minTick == null || tick.subTickOrder() < minTick.subTickOrder())) {
                        minTick = tick;
                    }

                    this.arr[dst++] = tick;
                }

                src++;
            }
        } catch (final Exception ex) {
            this.keepUnfiltered(src, dst, minTick);
            throw ex;
        }

        if (!this.isSorted) {
            this.unsortedPeekResult = minTick;
        }

        this.firstIndex = 0;
        this.lastIndexExclusive = dst;
        this.compact();
        return size != this.size();
    }

    private void keepUnfiltered(final int remainingStart, final int dst, final @Nullable ScheduledTick<T> processedMinTick) {
        final int remainingCount = this.lastIndexExclusive - remainingStart;
        System.arraycopy(this.arr, remainingStart, this.arr, dst, remainingCount);
        this.firstIndex = 0;
        this.lastIndexExclusive = dst + remainingCount;
        Arrays.fill(this.arr, this.lastIndexExclusive, this.arr.length, null);

        if (!this.isSorted) {
            ScheduledTick<T> minTick = processedMinTick;
            for (int i = dst; i < this.lastIndexExclusive; i++) {
                final ScheduledTick<T> tick = this.arr[i];
                if (minTick == null || tick.subTickOrder() < minTick.subTickOrder()) {
                    minTick = tick;
                }
            }

            this.unsortedPeekResult = minTick;
        }

        if (this.isEmpty()) {
            this.initEmpty();
        }
    }

    private static <T> ScheduledTick<T>[] copyArray(final ScheduledTick<T>[] src, final int size) {
        final ScheduledTick<T>[] copy = (ScheduledTick<T>[])new ScheduledTick[Math.max(INITIAL_CAPACITY, size)];
        if (size != 0) {
            System.arraycopy(src, 0, copy, 0, Math.min(src.length, size));
        }

        return copy;
    }
}
