package io.canvasmc.canvas.world.entities;

import java.util.Random;
import net.minecraft.server.level.ServerPlayer;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks where mobs may spawn against counting for every player near.
 */
@Normal
public class CappedPlayersTest {
    private static final int DISTANCES = 3;
    private static final int[] LIMITS = {70, 10, 0, 1, -1};

    @RepeatedTest(20)
    public void allowsWhatCountingForEachAllows(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        final int players = 1 + random.nextInt(300);
        final ViewerSlots slots = new ViewerSlots();
        for (int slot = 0; slot < players; ++slot) {
            slots.add(Mockito.mock(ServerPlayer.class));
        }
        final NearbyAreas areas = new NearbyAreas(DISTANCES + 1);
        for (int slot = 0; slot < players; ++slot) {
            areas.place(slot, random.nextInt(60), random.nextInt(60), random.nextInt(3), random.nextInt(5), random.nextInt(-1, 3), 60);
        }
        final NearbySlots[] chunks = new NearbySlots[40];
        for (int chunk = 0; chunk < chunks.length; ++chunk) {
            chunks[chunk] = new NearbySlots(slots, areas, random.nextInt(60), random.nextInt(60));
        }

        final CappedPlayers capped = new CappedPlayers(slots, LIMITS);
        final int[][] mobs = new int[players][LIMITS.length + 1];
        for (int slot = 0; slot < players; ++slot) {
            for (int category = 0; category < LIMITS.length; ++category) {
                capped.count(category, slot, mobs[slot][category] = random.nextInt(80));
            }
        }
        for (int step = 0; step < 2000; ++step) {
            final int slot = random.nextInt(players);
            final int more = random.nextInt(LIMITS.length + 1); // the last has no limit, as mobs of it never spawn
            capped.count(more, slot, ++mobs[slot][more]);

            final NearbySlots near = chunks[random.nextInt(chunks.length)];
            final int distance = random.nextInt(DISTANCES);
            final int category = random.nextInt(LIMITS.length);
            assertEquals(allowed(near, distance, mobs, category) > 0, capped.mayGetMobs(near, distance, category));
        }
        assertTrue(capped.isCurrent());
    }

    @Test
    public void knowsNobodyWhoJoinedAfterwards() {
        final ViewerSlots slots = new ViewerSlots();
        slots.add(Mockito.mock(ServerPlayer.class));
        final CappedPlayers capped = new CappedPlayers(slots, LIMITS);
        slots.remove(0);
        assertTrue(capped.isCurrent());
        assertEquals(0, slots.add(Mockito.mock(ServerPlayer.class)));
        assertFalse(capped.isCurrent());
    }

    private static int allowed(final NearbySlots near, final int distance, final int[][] mobs, final int category) {
        int allowed = Integer.MAX_VALUE;
        for (int slot = near.next(distance, 0); slot != -1; slot = near.next(distance, slot + 1)) {
            allowed = Math.min(allowed, LIMITS[category] - mobs[slot][category]);
        }
        return allowed == Integer.MAX_VALUE ? 0 : allowed;
    }
}
