package io.canvasmc.canvas.world.chunk;

import ca.spottedleaf.moonrise.common.util.CoordinateUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that a chunk stays at the stage it would have with a ticket for each player, on every tick.
 */
@Normal
public class HeldChunksTest {

    private static final int SIDE = 24;
    private static final int LOCK_SHIFT = 6;

    @RepeatedTest(20)
    public void keepsChunksAsOneTicketForEachPlayerDid(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        final int players = 1 + random.nextInt(12);
        final int delay = 1 + random.nextInt(30);
        final HeldChunks held = new HeldChunks();
        final SharedTickets shared = new SharedTickets(delay);
        final int[][] stages = new int[players][SIDE * SIDE];
        final int[][][] delayedUntil = new int[players][HeldChunks.TICKED + 1][SIDE * SIDE];

        for (int tick = 1; tick < 1_500; ++tick) {
            shared.tick = tick;
            for (int changed = random.nextInt(4); changed > 0; --changed) {
                final int player = random.nextInt(players);
                final HoldChanges changes = new HoldChanges();
                final boolean leaves = random.nextInt(8) == 0;
                for (int i = leaves ? SIDE * SIDE : random.nextInt(60); i > 0; --i) {
                    final int chunk = leaves ? i - 1 : random.nextInt(SIDE * SIDE);
                    final int from = stages[player][chunk];
                    final int to = leaves ? HeldChunks.NONE : random.nextInt(HeldChunks.TICKED + 1);
                    if (from == to || !leaves && to < from && random.nextBoolean()) {
                        continue;
                    }
                    if (to < from) {
                        delayedUntil[player][from][chunk] = tick + delay;
                    }
                    stages[player][chunk] = to;
                    changes.add(key(chunk), from, to);
                }
                apply(held, changes, shared);
            }
            for (int chunk = 0; chunk < SIDE * SIDE; ++chunk) {
                int expected = HeldChunks.NONE;
                for (int player = 0; player < players; ++player) {
                    expected = Math.max(expected, stages[player][chunk]);
                    for (int stage = HeldChunks.LOADED; stage <= HeldChunks.TICKED; ++stage) {
                        if (delayedUntil[player][stage][chunk] > tick) {
                            expected = Math.max(expected, stage);
                        }
                    }
                }
                assertEquals(expected, shared.stage(chunk), "Chunk " + chunk + " on tick " + tick);
            }
        }
    }

    @Test
    public void sharesOneTicketAndForgetsWhatNobodyHolds() {
        final HeldChunks held = new HeldChunks();
        final SharedTickets shared = new SharedTickets(10);
        final HoldChanges changes = new HoldChanges();
        for (int player = 0; player < 500; ++player) {
            changes.add(key(3), HeldChunks.NONE, HeldChunks.LOADED);
            changes.add(key(3), HeldChunks.LOADED, HeldChunks.GENERATED);
        }
        apply(held, changes, shared);
        assertTrue(changes.isEmpty());
        assertFalse(held.isEmpty());
        assertEquals(2, shared.changes);
        for (int player = 0; player < 500; ++player) {
            changes.add(key(3), HeldChunks.GENERATED, HeldChunks.NONE);
        }
        apply(held, changes, shared);
        assertEquals(3, shared.changes);
        assertTrue(held.isEmpty());
    }

    @Test
    public void refusesToGiveUpWhatNobodyHolds() {
        final HeldChunks held = new HeldChunks();
        final HoldChanges changes = new HoldChanges();
        changes.add(key(3), HeldChunks.TICKED, HeldChunks.NONE);
        assertThrows(IllegalStateException.class, () -> apply(held, changes, new SharedTickets(10)));
        assertThrows(IllegalArgumentException.class, () -> changes.add(key(3), HeldChunks.TICKED, HeldChunks.TICKED));
    }

    private static void apply(final HeldChunks held, final HoldChanges changes, final SharedTickets shared) {
        final List<Long> areas = new ArrayList<>();
        for (int i = 0; i < changes.size(); ++i) {
            if (!changes.isApplied(i)) {
                assertFalse(areas.contains(changes.area(i, LOCK_SHIFT)));
                areas.add(changes.area(i, LOCK_SHIFT));
                held.apply(changes, i, LOCK_SHIFT, shared);
            }
        }
        changes.clear();
    }

    // around the corner of four areas
    private static long key(final int chunk) {
        return CoordinateUtils.getChunkKey(chunk % SIDE - SIDE / 2, chunk / SIDE - SIDE / 2);
    }

    private static int chunk(final long key) {
        return CoordinateUtils.getChunkX(key) + SIDE / 2 + (CoordinateUtils.getChunkZ(key) + SIDE / 2) * SIDE;
    }

    private static final class SharedTickets implements HeldChunks.Tickets {

        private final int delay;
        private final int[] held = new int[SIDE * SIDE];
        private final int[][] delayedUntil = new int[HeldChunks.TICKED + 1][SIDE * SIDE];
        private int tick;
        private int changes;

        private SharedTickets(final int delay) {
            this.delay = delay;
        }

        @Override
        public void change(final long chunk, final int from, final int to) {
            final int index = chunk(chunk);
            assertEquals(from, this.held[index]);
            if (to < from) {
                this.delayedUntil[from][index] = this.tick + this.delay;
            }
            this.held[index] = to;
            ++this.changes;
        }

        private int stage(final int chunk) {
            int highest = this.held[chunk];
            for (int stage = highest + 1; stage <= HeldChunks.TICKED; ++stage) {
                if (this.delayedUntil[stage][chunk] > this.tick) {
                    highest = stage;
                }
            }
            return highest;
        }
    }
}
