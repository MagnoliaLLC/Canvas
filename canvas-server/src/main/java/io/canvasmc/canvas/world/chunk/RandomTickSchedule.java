package io.canvasmc.canvas.world.chunk;

import java.util.Arrays;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jspecify.annotations.Nullable;

/**
 * The pick each section's next random tick and the chunk's next precipitation draw land on, so a tick in which nothing
 * lands costs a comparison instead of a draw per pick. Only the region owning the chunk touches it.
 */
public final class RandomTickSchedule {

    private static final int PICK_RANGE = 4096;
    private static final int PRECIPITATION_RANGE = 48;
    private static final int INDEX_BITS = 12;
    private static final int INDEX_MASK = (1 << INDEX_BITS) - 1;
    private static final long NEVER = Long.MAX_VALUE;
    private static final long STALE = Long.MIN_VALUE;
    private static final int QUIET_TICKS = 100; // without a change nearby before it is worth finding out which blocks rest
    private static final double[] LOG_MISS = new double[PICK_RANGE + 1];
    private static final double LOG_PRECIPITATION_MISS = Math.log1p(-1.0 / PRECIPITATION_RANGE);

    static {
        for (int ticking = 0; ticking <= PICK_RANGE; ticking++) {
            LOG_MISS[ticking] = Math.log1p(-(double) ticking / PICK_RANGE);
        }
    }

    private final short[] ticking;
    private long @Nullable [] nextLandings; // made with the first tick, most chunks are too far from players for one
    private long picks;
    private long nextPrecipitation = STALE;
    private long nextEvent = STALE;
    private long tickStart;
    private long tickEnd;
    private int cursor;
    private int landedSection = -1;
    private long landedPick;
    private @Nullable Rest @Nullable [] rests; // of each section, and last of the top of the chunk

    // kept by those
    @Nullable TickingChunks<?> chunks;
    int index;
    long seen;
    long inhabited;
    boolean comparesSections = true;

    public RandomTickSchedule(final int sections) {
        this.ticking = new short[sections];
    }

    public static int section(final int landing) {
        return landing >>> INDEX_BITS;
    }

    public static int index(final int landing) {
        return landing & INDEX_MASK;
    }

    public void count(final int section, final int ticking) {
        final Rest rest = this.rests == null ? null : this.rests[section];
        if (rest != null && rest.rests) {
            if (rest.ticking == ticking) {
                return;
            }
            rest.wake();
        } else if (this.ticking[section] == ticking) {
            return;
        }

        this.land(section, ticking);
    }

    private void land(final int section, final int ticking) {
        this.ticking[section] = (short) ticking;
        if (this.nextLandings != null) {
            this.nextLandings[section] = STALE;
        }
        this.nextEvent = STALE;

        final TickingChunks<?> chunks = this.chunks;

        if (chunks != null) {
            chunks.lookAt(this.index);
        }
    }

    /**
     * Gets which block of a section a tick landed on, if that is not one of all those ticking in it
     *
     * @param section
     *     the section
     * @param index
     *     what it landed on
     *
     * @return where the block is, or {@code -1} if the section's own list has to be asked
     */
    public int awakeAt(final int section, final int index) {
        final Rest rest = this.rests == null ? null : this.rests[section];
        return rest == null || !rest.rests ? -1 : rest.awake[index] & 0xFFFF;
    }

    /**
     * Leaves out the blocks of a section which can't do anything, once nothing around it changed for a while
     *
     * @param level
     *     the world
     * @param chunk
     *     the chunk
     * @param section
     *     a section something just landed in
     */
    public void restBlocks(final ServerLevel level, final LevelChunk chunk, final int section) {
        final Rest rest = this.restOf(section);
        if (rest.isDue(rest.changesAround(level.canvas$sectionChanges, chunk, section), this.seen)) {
            final int ticking = this.ticking[section];
            rest.fallAsleep(RestingBlocks.awakeIn(level, chunk, section), ticking);
            if (rest.awake.length != ticking) {
                this.land(section, rest.awake.length);
            }
        }
    }

    /**
     * Stops looking for water to freeze if there is none, once nothing in the chunk changed for a while
     *
     * @param level
     *     the world
     * @param chunk
     *     the chunk
     */
    public void restTop(final ServerLevel level, final LevelChunk chunk) {
        final int top = this.ticking.length;
        final Rest rest = this.restOf(top);
        if (rest.isDue(rest.changesIn(level.canvas$sectionChanges, chunk), this.seen) && RestingBlocks.isDryOnTop(chunk)) {
            rest.fallAsleep(Rest.NONE, 0);
            this.nextPrecipitation = NEVER;
        }
    }

    private Rest restOf(final int section) {
        if (this.rests == null) {
            this.rests = new Rest[this.ticking.length + 1];
        }
        if (this.rests[section] == null) {
            this.rests[section] = new Rest();
        }

        return this.rests[section];
    }

    /**
     * Ticks all blocks again wherever something changed around those left out
     *
     * @param level
     *     the world
     * @param chunk
     *     the chunk
     */
    public void wakeChanged(final ServerLevel level, final LevelChunk chunk) {
        if (this.rests == null) {
            return;
        }

        final int top = this.ticking.length;
        for (int section = 0; section < top; ++section) {
            final Rest rest = this.rests[section];
            if (rest != null && rest.rests && rest.changesAround(level.canvas$sectionChanges, chunk, section) != rest.changes) {
                this.wake(section);
            }
        }

        final Rest rest = this.rests[top];
        if (rest != null && rest.rests && (level.isRaining() || rest.changesIn(level.canvas$sectionChanges, chunk) != rest.changes)) {
            rest.wake();
            this.nextPrecipitation = STALE;
            this.nextEvent = STALE;
        }
    }

    /**
     * Ticks all blocks of a section again
     *
     * @param section
     *     the section
     */
    public void wake(final int section) {
        final Rest rest = this.rests == null ? null : this.rests[section];
        if (rest != null && rest.rests) {
            rest.wake();
            this.land(section, rest.ticking);
        }
    }

    /**
     * The ticks from the next one on in which nothing lands, unless the blocks change until then.
     */
    public long idleTicks(final int tickSpeed) {
        if (this.nextEvent == STALE) {
            return 0L;
        }

        return tickSpeed <= 0 ? Long.MAX_VALUE : Math.max(0L, (this.nextEvent - this.picks) / tickSpeed);
    }

    /**
     * Leaves out picks which nothing lands on.
     */
    void pass(final long picks) {
        this.picks += picks;
    }

    /**
     * The ticks the chunk was inhabited for while others kept count of them.
     */
    public long inhabitedTicks() {
        final TickingChunks<?> chunks = this.chunks;

        return chunks == null ? this.inhabited : this.inhabited + chunks.inhabited(this.index);
    }

    /**
     * If the chunk's sections are to be compared with those counted here, as a plugin may have put others in their place.
     */
    public boolean comparesSections() {
        return this.comparesSections;
    }

    public boolean idle(final int tickSpeed) {
        final long end = this.picks + tickSpeed;

        if (this.nextEvent < end) {
            return false;
        }

        this.picks = end;

        return true;
    }

    public int begin(final int tickSpeed, final RandomSource random) {
        this.tickStart = this.picks;
        this.tickEnd = this.picks + tickSpeed;
        this.picks = this.tickEnd;
        this.cursor = 0;
        this.landedSection = -1;

        long next = this.nextPrecipitation;

        if (next == STALE) {
            next = this.tickStart + misses(random, LOG_PRECIPITATION_MISS);
        }

        int landed = 0;

        while (next < this.tickEnd) {
            landed++;
            next += 1 + misses(random, LOG_PRECIPITATION_MISS);
        }

        this.nextPrecipitation = next;

        return landed;
    }

    /**
     * The next landing of the started tick, read with {@link #section(int)} and {@link #index(int)}, or {@code -1}
     * once it has none left.
     */
    public int nextLanding(final RandomSource random) {
        if (this.nextLandings == null) {
            this.nextLandings = new long[this.ticking.length];
            Arrays.fill(this.nextLandings, STALE);
        }

        final long[] nextLandings = this.nextLandings;

        if (this.landedSection >= 0) {
            nextLandings[this.landedSection] = wait(this.landedPick + 1, this.ticking[this.landedSection], random);
            this.landedSection = -1;
        }

        for (int section = this.cursor; section < nextLandings.length; section++) {
            long next = nextLandings[section];

            if (next == STALE) {
                next = wait(this.tickStart, this.ticking[section], random);
                nextLandings[section] = next;
            }

            if (next < this.tickEnd) {
                this.cursor = section;
                this.landedSection = section;
                this.landedPick = next;

                return section << INDEX_BITS | uniformBelow(random, this.ticking[section]);
            }
        }

        this.cursor = nextLandings.length;
        this.nextEvent = this.earliest();

        return -1;
    }

    private long earliest() {
        long earliest = this.nextPrecipitation;

        for (final long next : this.nextLandings) {
            earliest = Math.min(earliest, next);
        }

        return earliest;
    }

    private static long wait(final long from, final int ticking, final RandomSource random) {
        return ticking == 0 ? NEVER : from + misses(random, LOG_MISS[ticking]);
    }

    private static long misses(final RandomSource random, final double logMiss) {
        return (long) (Math.log(1.0 - random.nextDouble()) / logMiss);
    }

    private static int uniformBelow(final RandomSource random, final int bound) {
        if (bound == 1) {
            return 0;
        }

        final int bits = Integer.SIZE - Integer.numberOfLeadingZeros(bound - 1);
        int value;

        do {
            value = (int) (random.nextLong() >>> (Long.SIZE - bits));
        } while (value >= bound);

        return value;
    }

    /** What is left out of a section while the blocks around it stay as they are */
    private static final class Rest {
        private static final short[] NONE = new short[0];

        private boolean rests;
        private short[] awake = NONE;
        private int ticking; // with those left out
        private int changes;
        private long since; // the tick the changes were seen first in
        private long around = Long.MIN_VALUE;

        private boolean isDue(final int changes, final long tick) {
            if (this.rests) {
                return false;
            }
            if (this.changes != changes || this.since > tick) {
                this.changes = changes;
                this.since = tick;
            }

            return tick - this.since >= QUIET_TICKS;
        }

        private void fallAsleep(final short[] awake, final int ticking) {
            this.rests = true;
            this.awake = awake;
            this.ticking = ticking;
        }

        private void wake() {
            this.rests = false;
            this.awake = NONE;
        }

        private int changesAround(final SectionChanges changes, final LevelChunk chunk, final int section) {
            if (this.around == Long.MIN_VALUE) {
                final int x = chunk.locX << 4;
                final int y = chunk.getSectionYFromSectionIndex(section) << 4;
                final int z = chunk.locZ << 4;
                this.around = SectionChanges.sectionsAround(x, y, z, x + 15, y + 15, z + 15);
            }

            return changes.in(this.around);
        }

        private int changesIn(final SectionChanges changes, final LevelChunk chunk) {
            int count = 0;
            for (int section = 0; section < chunk.getSectionsCount(); ++section) {
                count += changes.at(SectionChanges.index(chunk.locX, chunk.getSectionYFromSectionIndex(section), chunk.locZ));
            }

            return count;
        }
    }
}
