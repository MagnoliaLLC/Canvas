package io.canvasmc.canvas.world.chunk;

import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/**
 * The chunks a region ticks the blocks of, each with the tick something next happens to them in, so that a chunk isn't
 * touched in the ticks before.
 *
 * @implNote What is needed of every chunk in every tick is kept side by side here, as reading it from the chunks takes most
 *     of the time. Only whoever ticks, merges or splits the region changes anything.
 */
public final class TickingChunks<C> {
    // world editors swap sections without telling anybody, so each chunk is looked at this often
    private static final int MOST_TICKS_UNSEEN = 8;
    private static final int FIRST_CAPACITY = 4;

    private Object[] chunks = new Object[FIRST_CAPACITY];
    private RandomTickSchedule[] schedules = new RandomTickSchedule[FIRST_CAPACITY];
    private long[] positions = new long[FIRST_CAPACITY];
    private long[] due = new long[FIRST_CAPACITY];
    private int[] inhabited = new int[FIRST_CAPACITY]; // ticks the schedule wasn't told of
    private long[] compared = new long[FIRST_CAPACITY]; // when its sections are to be compared again
    private int size;
    private long tick;
    private int tickSpeed;

    /**
     * Adds a chunk, which leaves the region it was in
     *
     * @param chunk
     *     the chunk
     * @param schedule
     *     its schedule
     * @param position
     *     its packed position
     */
    public void add(final C chunk, final RandomTickSchedule schedule, final long position) {
        final TickingChunks<?> from = schedule.chunks;
        if (from == this) {
            return;
        }
        if (from != null) {
            from.remove(schedule);
        }

        final int index = this.size++;
        if (index == this.chunks.length) {
            this.grow(index << 1);
        }
        this.chunks[index] = chunk;
        this.schedules[index] = schedule;
        this.positions[index] = position;
        this.due[index] = 0L;
        this.inhabited[index] = 0;
        this.compared[index] = 0L;
        schedule.chunks = this;
        schedule.index = index;
        schedule.seen = this.tick;
    }

    private void grow(final int capacity) {
        this.chunks = Arrays.copyOf(this.chunks, capacity);
        this.schedules = Arrays.copyOf(this.schedules, capacity);
        this.positions = Arrays.copyOf(this.positions, capacity);
        this.due = Arrays.copyOf(this.due, capacity);
        this.inhabited = Arrays.copyOf(this.inhabited, capacity);
        this.compared = Arrays.copyOf(this.compared, capacity);
    }

    /**
     * Removes a chunk, if it is here
     *
     * @param schedule
     *     the chunk's schedule
     */
    public void remove(final RandomTickSchedule schedule) {
        if (schedule.chunks != this) {
            return;
        }

        this.settle(schedule);
        final int index = schedule.index;
        final int last = --this.size;
        this.chunks[index] = this.chunks[last];
        this.schedules[index] = this.schedules[last];
        this.positions[index] = this.positions[last];
        this.due[index] = this.due[last];
        this.inhabited[index] = this.inhabited[last];
        this.compared[index] = this.compared[last];
        this.schedules[index].index = index;
        this.chunks[last] = null;
        this.schedules[last] = null;
        schedule.chunks = null;
    }

    // tells it all that went by since it was seen
    private void settle(final RandomTickSchedule schedule) {
        this.catchUp(schedule, this.tick);
        schedule.inhabited += this.inhabited[schedule.index];
        this.inhabited[schedule.index] = 0;
    }

    private void catchUp(final RandomTickSchedule schedule, final long tick) {
        schedule.pass((tick - schedule.seen) * this.tickSpeed);
        schedule.seen = tick;
    }

    void lookAt(final int index) {
        this.due[index] = 0L;
    }

    int inhabited(final int index) {
        final int[] inhabited = this.inhabited;
        return index < inhabited.length ? inhabited[index] : 0; // may be asked by a thread that ticks another region
    }

    /**
     * Ticks each chunk something happens in, or may have
     *
     * @param tickSpeed
     *     the random tick speed
     * @param ticker
     *     ticks a chunk, as part of which its schedule is asked for this tick
     */
    @SuppressWarnings("unchecked")
    public void tick(final int tickSpeed, final Consumer<C> ticker) {
        if (tickSpeed != this.tickSpeed) {
            for (int index = 0; index < this.size; ++index) {
                this.catchUp(this.schedules[index], this.tick);
                this.due[index] = 0L;
            }
            this.tickSpeed = tickSpeed;
        }

        final long tick = ++this.tick;
        for (int index = 0; index < this.size; ++index) {
            if (this.due[index] > tick) {
                continue;
            }

            final RandomTickSchedule schedule = this.schedules[index];
            this.catchUp(schedule, tick - 1L);
            schedule.seen = tick; // counted by the schedule itself
            schedule.comparesSections = this.compared[index] <= tick;
            if (schedule.comparesSections) {
                this.compared[index] = nextComparison(this.positions[index], tick);
            }
            ticker.accept((C) this.chunks[index]);
            schedule.comparesSections = true;
            if (schedule.chunks == this) {
                this.due[schedule.index] = Math.min(tick + 1L + Math.min(schedule.idleTicks(tickSpeed), MOST_TICKS_UNSEEN), this.compared[schedule.index]);
            }
        }
    }

    // most chunks are added along with those around them, so neighbors take turns
    private static long nextComparison(final long position, final long tick) {
        return tick + MOST_TICKS_UNSEEN - Math.floorMod(tick + (position ^ position >>> 32), MOST_TICKS_UNSEEN);
    }

    /**
     * Counts a tick for each chunk near enough to a player, as inhabited
     *
     * @param near
     *     the chunks near enough
     */
    public void inhabit(final NatureSpawnChunkMap near) {
        for (int index = 0; index < this.size; ++index) {
            if (near.contains(this.positions[index])) {
                ++this.inhabited[index];
            }
        }
    }

    /**
     * Gets the chunks near enough to a player
     *
     * @param near
     *     the chunks near enough
     * @param into
     *     where they are added
     */
    @SuppressWarnings("unchecked")
    public void collect(final NatureSpawnChunkMap near, final List<C> into) {
        for (int index = 0; index < this.size; ++index) {
            if (near.contains(this.positions[index])) {
                into.add((C) this.chunks[index]);
            }
        }
    }

    /**
     * Gets the number of chunks
     *
     * @return the number of chunks
     */
    public int size() {
        return this.size;
    }
}
