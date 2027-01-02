package io.canvasmc.canvas.threadedregions;

import ca.spottedleaf.common.time.TickData;
import ca.spottedleaf.common.time.TickTime;
import java.util.ArrayDeque;
import java.util.Arrays;
import org.jspecify.annotations.Nullable;

/**
 * The times of a region's ticks of the last minutes, in a few bytes each, as there may be a thousand regions and nobody
 * looks at most of them.
 *
 * @implNote Keeps what a report is made of: when a tick started and ended, its CPU time, and the tasks between ticks. Not
 *     thread-safe, as its handle guards it.
 */
public final class TickHistory {
    private static final int BLOCK_BYTES = 2048;
    private static final int MOST_TICK_BYTES = 6 * 10;

    private final ArrayDeque<Block> blocks = new ArrayDeque<>();
    private final long interval;
    private byte[] filling = new byte[256]; // of the last block

    /**
     * Creates a new history
     *
     * @param interval
     *     the longest time reports are made of, in nanoseconds
     */
    public TickHistory(final long interval) {
        this.interval = interval;
    }

    /**
     * Adds a tick, the latest one
     *
     * @param time
     *     the times of the tick
     */
    public void add(final TickTime time) {
        for (Block first = this.blocks.peekFirst(); first != null && time.tickStart() - first.lastEnd > this.interval; first = this.blocks.peekFirst()) {
            this.blocks.pollFirst();
        }

        Block block = this.blocks.peekLast();
        if (block == null || block.size + MOST_TICK_BYTES > BLOCK_BYTES) {
            if (block != null) {
                block.bytes = Arrays.copyOf(this.filling, block.size);
            }
            block = new Block(time.tickStart());
            this.blocks.addLast(block);
        }
        if (block.size + MOST_TICK_BYTES > this.filling.length) {
            this.filling = Arrays.copyOf(this.filling, Math.min(BLOCK_BYTES, this.filling.length << 1));
        }

        final boolean followsLast = time.previousTickStart() == block.lastStart;
        final long length = time.tickLength();
        final long tasks = time.intermediateTaskExecutionTime();
        int size = this.write(block.size, time.tickStart() - block.lastStart << 1 | (followsLast ? 0L : 1L));
        if (!followsLast) {
            size = this.write(size, time.tickStart() - time.previousTickStart());
        }
        size = this.write(size, length);
        size = this.write(size, tasks);
        if (time.supportCPUTime()) {
            size = this.write(size, zigzag(length - time.tickCpuTime()));
            size = this.write(size, zigzag(tasks - time.intermediateTaskExecutionTimeCPU()));
        }
        block.size = size;
        block.measuresCpu = time.supportCPUTime();
        block.lastStart = time.tickStart();
        block.lastEnd = time.tickEnd();
    }

    private int write(final int at, final long value) {
        int index = at;
        long left = value;
        while ((left & ~0x7FL) != 0L) {
            this.filling[index++] = (byte) (left | 0x80L);
            left >>>= 7;
        }
        this.filling[index++] = (byte) left;
        return index;
    }

    private static long zigzag(final long value) {
        return value << 1 ^ value >> 63;
    }

    /**
     * Reports the ticks of the last while
     *
     * @param interval
     *     how long to look back from the latest tick, in nanoseconds
     * @param inProgress
     *     the tick under way, if any
     * @param now
     *     the current time
     * @param tickInterval
     *     the time from one tick to the next, if all goes well
     *
     * @return the report, or {@code null} if there is no tick
     */
    public TickData.@Nullable TickReportData report(final long interval, final @Nullable TickTime inProgress, final long now, final long tickInterval) {
        final TickData data = new TickData(interval);
        final Block last = this.blocks.peekLast();
        for (final Block block : this.blocks) {
            if (last.lastStart - block.lastEnd <= interval) {
                new Reader(block, block == last ? this.filling : block.bytes).addTo(data);
            }
        }
        return data.generateTickReport(inProgress, now, tickInterval);
    }

    private static final class Block {
        private final long firstStart;
        private byte @Nullable [] bytes; // once it is full
        private int size;
        private boolean measuresCpu;
        private long lastStart;
        private long lastEnd;

        private Block(final long firstStart) {
            this.firstStart = firstStart;
            this.lastStart = firstStart;
        }
    }

    private static final class Reader {
        private final Block block;
        private final byte[] bytes;
        private int index;

        private Reader(final Block block, final byte[] bytes) {
            this.block = block;
            this.bytes = bytes;
        }

        private void addTo(final TickData data) {
            long start = this.block.firstStart;
            while (this.index < this.block.size) {
                final long head = this.next();
                final long lastStart = start;
                start += head >> 1;
                final long previousStart = (head & 1L) == 0L ? lastStart : start - this.next();
                final long length = this.next();
                final long tasks = this.next();
                final long cpu = this.block.measuresCpu ? length - this.nextSigned() : 0L;
                final long tasksCpu = this.block.measuresCpu ? tasks - this.nextSigned() : 0L;
                data.addDataFrom(new TickTime(previousStart, start, start, 0L, start + length, cpu, tasks, tasksCpu, this.block.measuresCpu));
            }
        }

        private long next() {
            long value = 0L;
            for (int shift = 0; ; shift += 7) {
                final byte part = this.bytes[this.index++];
                value |= (long) (part & 0x7F) << shift;
                if (part >= 0) {
                    return value;
                }
            }
        }

        private long nextSigned() {
            final long value = this.next();
            return value >>> 1 ^ -(value & 1L);
        }
    }
}
