package io.canvasmc.canvas.world.entities;

import ca.spottedleaf.moonrise.common.list.ReferenceList;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import net.minecraft.server.level.ServerPlayer;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks who is near each chunk against measuring how far everyone is, while players walk, jump far away, change how far
 * they are near things from, come and leave.
 */
@Normal
public class NearbySlotsTest {
    private static final int DISTANCES = 3;
    private static final int PLAYERS = 200;
    private static final int SIZE = 14;

    private final NearbyAreas areas = new NearbyAreas(DISTANCES);
    private final ViewerSlots slots = new ViewerSlots();
    private final List<ServerPlayer> players = new ArrayList<>();
    private final int[][] placed = new int[PLAYERS][]; // x, z and the distances, null while it is nowhere

    private boolean isNear(final int slot, final int distance, final int chunkX, final int chunkZ) {
        final int[] at = this.placed[slot];
        return at != null && Math.max(Math.abs(at[0] - chunkX), Math.abs(at[1] - chunkZ)) <= at[2 + distance];
    }

    private void check(final NearbySlots[] kept, final Random random) {
        for (int index = 0; index < kept.length; ++index) {
            final int chunkX = index % SIZE - SIZE / 2;
            final int chunkZ = index / SIZE - SIZE / 2;
            boolean any = false;
            for (int distance = 0; distance < DISTANCES; ++distance) {
                final List<Integer> expected = new ArrayList<>();
                for (int slot = 0; slot < PLAYERS; ++slot) {
                    if (this.isNear(slot, distance, chunkX, chunkZ)) {
                        expected.add(slot);
                    }
                }
                any |= !expected.isEmpty();
                assertEquals(!expected.isEmpty(), this.areas.isAnyoneNear(distance, chunkX, chunkZ, -1));
                final int except = expected.isEmpty() ? 0 : expected.get(random.nextInt(expected.size()));
                assertEquals(expected.stream().anyMatch(slot -> slot != except), this.areas.isAnyoneNear(distance, chunkX, chunkZ, except));
            }
            if (!any) {
                kept[index] = null; // it is only good while somebody is near
                continue;
            }
            if (kept[index] == null) {
                kept[index] = new NearbySlots(this.slots, this.areas, chunkX, chunkZ);
            }
            this.check(kept[index], chunkX, chunkZ, random);
        }
    }

    private void check(final NearbySlots near, final int chunkX, final int chunkZ, final Random random) {
        for (int distance = 0; distance < DISTANCES; ++distance) {
            final List<Integer> expected = new ArrayList<>();
            final Set<ServerPlayer> expectedPlayers = new HashSet<>();
            for (int slot = 0; slot < PLAYERS; ++slot) {
                assertEquals(this.isNear(slot, distance, chunkX, chunkZ), near.contains(distance, slot));
                if (this.isNear(slot, distance, chunkX, chunkZ)) {
                    expected.add(slot);
                    expectedPlayers.add(this.players.get(slot));
                }
            }

            assertEquals(expected.isEmpty(), near.isEmpty(distance));
            final List<Integer> walked = new ArrayList<>();
            for (int slot = near.next(distance, 0); slot != -1; slot = near.next(distance, slot + 1)) {
                walked.add(slot);
            }
            assertEquals(expected, walked);
            final List<Integer> read = new ArrayList<>();
            for (int word = 0; word < PLAYERS / Long.SIZE + 2; ++word) {
                for (long left = near.word(distance, word); left != 0L; left &= left - 1L) {
                    read.add(word * Long.SIZE + Long.numberOfTrailingZeros(left));
                }
            }
            assertEquals(expected, read);

            final long[] some = new long[4];
            final int looked = random.nextInt(PLAYERS);
            some[looked >> 6] |= 1L << looked;
            assertEquals(expected.contains(looked), near.anyOf(distance, some));

            final ReferenceList<ServerPlayer> list = near.players(distance);
            if (expected.isEmpty()) {
                assertNull(list);
                continue;
            }
            final Set<ServerPlayer> listed = new HashSet<>();
            for (final ServerPlayer player : list) {
                listed.add(player);
            }
            assertEquals(expected.size(), list.size());
            assertEquals(expectedPlayers, listed);
        }
    }

    @RepeatedTest(10)
    public void knowsWhoMeasuringFinds(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        for (int index = 0; index < PLAYERS; ++index) {
            final ServerPlayer player = Mockito.mock(ServerPlayer.class);
            this.slots.add(player);
            this.players.add(player);
        }

        final NearbySlots[] kept = new NearbySlots[SIZE * SIZE];
        for (int step = 0; step < 4000; ++step) {
            final int slot = random.nextInt(step < 1000 ? 10 : PLAYERS); // the later ones need more words
            final int[] at = this.placed[slot];
            if (at == null || random.nextInt(4) == 0) {
                this.placed[slot] = new int[]{random.nextInt(-20, 20), random.nextInt(-20, 20), random.nextInt(4), 2, random.nextInt(-1, 6)};
            } else if (random.nextInt(step < 3000 ? 8 : 2) == 0) {
                this.placed[slot] = null;
            } else {
                at[0] += random.nextInt(-1, 2);
                at[1] += random.nextInt(-1, 2);
            }

            final int[] to = this.placed[slot];
            if (to == null) {
                this.areas.place(slot, 0, 0, NearbyAreas.NOWHERE, NearbyAreas.NOWHERE, NearbyAreas.NOWHERE);
            } else {
                this.areas.place(slot, to[0], to[1], to[2], to[3], to[4]);
            }
            if (step % 40 == 0) {
                this.check(kept, random);
            } else {
                for (int index = 0; index < kept.length; ++index) {
                    final int chunkX = index % SIZE - SIZE / 2;
                    final int chunkZ = index / SIZE - SIZE / 2;
                    if (kept[index] != null && !this.areas.isAnyoneNear(0, chunkX, chunkZ, -1) && !this.areas.isAnyoneNear(1, chunkX, chunkZ, -1) && !this.areas.isAnyoneNear(2, chunkX, chunkZ, -1)) {
                        kept[index] = null;
                    }
                }
            }
        }
        this.check(kept, random);
    }

    @RepeatedTest(10)
    public void goesOverWhatOnlyOneAreaHas(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        for (int step = 0; step < 500; ++step) {
            final int[] one = {random.nextInt(-6, 7), random.nextInt(-6, 7), random.nextInt(-1, 7)};
            final int[] other = {random.nextInt(-6, 7), random.nextInt(-6, 7), random.nextInt(-1, 7)};
            final Set<Long> expected = new HashSet<>();
            for (int x = one[0] - one[2]; x <= one[0] + one[2]; ++x) {
                for (int z = one[1] - one[2]; z <= one[1] + one[2]; ++z) {
                    if (Math.max(Math.abs(x - other[0]), Math.abs(z - other[1])) > other[2]) {
                        expected.add((long)x << 32 | z & 0xFFFFFFFFL);
                    }
                }
            }
            final Set<Long> found = new HashSet<>();
            NearbyAreas.forOnly(one[0], one[1], one[2], other[0], other[1], other[2], (x, z) -> assertTrue(found.add((long)x << 32 | z & 0xFFFFFFFFL)));
            assertEquals(expected, found);
        }
    }

    @Test
    public void forgetsLinesNobodyIsNear() {
        this.areas.place(3, 5, 5, 1, 2, 0);
        assertTrue(this.areas.alongX(7) != null && this.areas.alongZ(3) != null);
        assertFalse(this.areas.alongX(8) != null);
        this.areas.place(3, 5, 5, NearbyAreas.NOWHERE, NearbyAreas.NOWHERE, NearbyAreas.NOWHERE);
        for (int at = 0; at < 12; ++at) {
            assertNull(this.areas.alongX(at));
            assertNull(this.areas.alongZ(at));
        }
    }
}
