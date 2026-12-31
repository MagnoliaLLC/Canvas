package io.canvasmc.canvas.world.entities;

import ca.spottedleaf.moonrise.common.list.ReferenceList;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.server.level.ServerPlayer;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Checks who is near by each distance against a plain set for each, while players come and leave and more slots are needed.
 */
@Normal
public class NearbySlotsTest {
    private static final int DISTANCES = 5;
    private static final int PLAYERS = 400;

    @RepeatedTest(10)
    public void holdsWhatASetForEachDistanceHolds(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        final ViewerSlots slots = new ViewerSlots();
        final List<ServerPlayer> players = new ArrayList<>();
        for (int index = 0; index < PLAYERS; ++index) {
            final ServerPlayer player = Mockito.mock(ServerPlayer.class);
            slots.add(player);
            players.add(player);
        }

        final NearbySlots near = new NearbySlots(slots, DISTANCES);
        final List<TreeSet<Integer>> expected = new ArrayList<>();
        for (int distance = 0; distance < DISTANCES; ++distance) {
            expected.add(new TreeSet<>());
        }
        for (int step = 0; step < 4000; ++step) {
            final int distance = random.nextInt(DISTANCES);
            final int slot = random.nextInt(step < 500 ? 40 : PLAYERS); // the later ones need more words
            final TreeSet<Integer> set = expected.get(distance);
            if (random.nextInt(step < 3000 ? 3 : 1) != 0) {
                assertEquals(set.add(slot), near.add(distance, slot));
            } else {
                assertEquals(set.remove(slot), near.remove(distance, slot));
            }
            assertEquals(set.contains(slot), near.contains(distance, slot));
            assertEquals(expected.stream().allMatch(Set::isEmpty), near.isEmpty());
            if (step % 50 == 0) {
                check(near, expected, players, random.nextBoolean());
            }
        }
        check(near, expected, players, true);
    }

    private static void check(final NearbySlots near, final List<TreeSet<Integer>> expected, final List<ServerPlayer> players, final boolean lists) {
        for (int distance = 0; distance < DISTANCES; ++distance) {
            final TreeSet<Integer> set = expected.get(distance);
            assertEquals(set.size(), near.size(distance));
            final List<Integer> walked = new ArrayList<>();
            for (int slot = near.next(distance, 0); slot != -1; slot = near.next(distance, slot + 1)) {
                walked.add(slot);
            }
            assertEquals(new ArrayList<>(set), walked);
            final List<Integer> read = new ArrayList<>();
            for (int word = 0; word < PLAYERS / Long.SIZE + 2; ++word) {
                for (long left = near.word(distance, word); left != 0L; left &= left - 1L) {
                    read.add(word * Long.SIZE + Long.numberOfTrailingZeros(left));
                }
            }
            assertEquals(walked, read);

            if (!lists) {
                continue;
            }
            final ReferenceList<ServerPlayer> list = near.players(distance);
            if (set.isEmpty()) {
                assertNull(list);
                continue;
            }
            final Set<ServerPlayer> listed = new HashSet<>();
            for (final ServerPlayer player : list) {
                listed.add(player);
            }
            final Set<ServerPlayer> wanted = new HashSet<>();
            for (final int slot : set) {
                wanted.add(players.get(slot));
            }
            assertEquals(set.size(), list.size());
            assertEquals(wanted, listed);
        }
    }
}
