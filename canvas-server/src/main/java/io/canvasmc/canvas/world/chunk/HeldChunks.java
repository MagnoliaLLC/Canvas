package io.canvasmc.canvas.world.chunk;

import ca.spottedleaf.concurrentutil.map.concurrent.longs.ConcurrentChainedLong2ReferenceHashTable;
import ca.spottedleaf.moonrise.common.util.CoordinateUtils;

/**
 * How many players hold each chunk of a world, for each stage a player takes the chunks around it through.
 * <p>
 * Everyone near a chunk wants it, but it only goes by the highest stage any of them holds it at. So they share one
 * ticket for that stage, and once the last of them gives the stage up, a delayed one is left behind. A chunk keeps the
 * level it had with a ticket for each of them, for as long: whatever was given up before would have kept it at no more
 * than that stage, and for less long than what is left behind.
 * <p>
 * Guarded by the ticket lock covering the chunk.
 */
public final class HeldChunks {

    public static final int NONE = 0;
    public static final int LOADED = 1;
    public static final int GENERATED = 2;
    public static final int TICKED = 3;

    private static final int SECTION_SHIFT = 4; // a ticket lock covers no less
    private static final int SECTION_MASK = (1 << SECTION_SHIFT) - 1;
    private static final int STAGE_SHIFT = 2;

    private final ConcurrentChainedLong2ReferenceHashTable<Section> sections = new ConcurrentChainedLong2ReferenceHashTable<>();

    /**
     * Applies the changes from the given one on that are in the same area as it, whose ticket lock is held, in their order.
     */
    public void apply(final HoldChanges changes, final int first, final int areaShift, final Tickets tickets) {
        final long area = changes.area(first, areaShift);
        Section section = null;
        for (int i = first, size = changes.size(); i < size; ++i) {
            if (changes.isApplied(i) || changes.area(i, areaShift) != area) {
                continue;
            }
            final long chunk = changes.chunk(i);
            final int from = changes.from(i);
            final int to = changes.to(i);
            changes.setApplied(i);
            if (section == null || !section.covers(chunk)) {
                section = this.sections.computeIfAbsent(sectionKey(chunk), Section::new);
            }
            final int before = section.highest(chunk);
            section.change(chunk, from, to);
            final int after = section.highest(chunk);
            if (before != after) {
                tickets.change(chunk, before, after);
            }
            if (section.held == 0) {
                this.sections.remove(section.key);
                section = null;
            }
        }
    }

    public boolean isEmpty() {
        return this.sections.isEmpty();
    }

    private static long sectionKey(final long chunk) {
        return CoordinateUtils.getChunkKey(CoordinateUtils.getChunkX(chunk) >> SECTION_SHIFT, CoordinateUtils.getChunkZ(chunk) >> SECTION_SHIFT);
    }

    /**
     * The tickets shared by the players.
     */
    public interface Tickets {

        /**
         * Replaces the ticket for one stage of a chunk by the one for another. A higher stage than the new one is kept for
         * a while.
         */
        void change(long chunk, int from, int to);
    }

    private static final class Section {

        private final long key;
        private final int[] players = new int[1 << SECTION_SHIFT + SECTION_SHIFT + STAGE_SHIFT];
        private int held;

        private Section(final long key) {
            this.key = key;
        }

        private boolean covers(final long chunk) {
            return sectionKey(chunk) == this.key;
        }

        // the stages of a chunk are next to each other
        private static int index(final long chunk) {
            return ((CoordinateUtils.getChunkZ(chunk) & SECTION_MASK) << SECTION_SHIFT | CoordinateUtils.getChunkX(chunk) & SECTION_MASK) << STAGE_SHIFT;
        }

        private int highest(final long chunk) {
            final int index = index(chunk);
            for (int stage = TICKED; stage > NONE; --stage) {
                if (this.players[index | stage] != 0) {
                    return stage;
                }
            }
            return NONE;
        }

        private void change(final long chunk, final int from, final int to) {
            final int index = index(chunk);
            if (from != NONE) {
                if (this.players[index | from] == 0) {
                    throw new IllegalStateException("Nobody holds chunk " + CoordinateUtils.getChunkX(chunk) + ", " + CoordinateUtils.getChunkZ(chunk) + " at stage " + from);
                }
                --this.players[index | from];
                --this.held;
            }
            if (to != NONE) {
                ++this.players[index | to];
                ++this.held;
            }
        }
    }
}
