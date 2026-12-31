package io.canvasmc.canvas.world.entities;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Checks what the slots find near a position against looking at every player, with some players in another chunk than the
 * one they are counted in.
 */
@Normal
public class NearbyLookupTest {
    private static final int PLAYERS = 150;
    private static final int CHUNKS = 3;
    private static final double CLOSE = CHUNKS << 4;

    private record Standing(ServerPlayer player, int slot, double x, double y, double z, int chunkX, int chunkZ) {
        private double squaredDistance(final double x, final double y, final double z) {
            return (this.x - x) * (this.x - x) + (this.y - y) * (this.y - y) + (this.z - z) * (this.z - z);
        }
    }

    private final ViewerSlots slots = new ViewerSlots();
    private final List<Standing> standing = new ArrayList<>();

    private void place(final Random random) {
        for (int index = 0; index < PLAYERS; ++index) {
            final ServerPlayer player = Mockito.mock(ServerPlayer.class);
            final int slot = this.slots.add(player);
            final double x = random.nextDouble(-90.0, 90.0);
            final double y = random.nextDouble(-20.0, 20.0);
            final double z = random.nextDouble(-90.0, 90.0);
            final boolean strayed = random.nextInt(10) == 0;
            final int chunkX = strayed ? 1000 : Mth.floor(x) >> 4;
            final int chunkZ = Mth.floor(z) >> 4;
            this.slots.count(slot, chunkX, chunkZ);
            this.slots.move(slot, x, y, z);
            this.standing.add(new Standing(player, slot, x, y, z, chunkX, chunkZ));
        }
        for (int index = 0; index < PLAYERS / 5; ++index) {
            this.slots.remove(this.standing.remove(random.nextInt(this.standing.size())).slot());
        }
    }

    private NearbySlots near(final double x, final double z) {
        final NearbySlots near = new NearbySlots(this.slots, 1);
        for (final Standing other : this.standing) {
            if (Math.max(Math.abs(other.chunkX() - (Mth.floor(x) >> 4)), Math.abs(other.chunkZ() - (Mth.floor(z) >> 4))) <= CHUNKS) {
                near.add(0, other.slot());
            }
        }
        return near;
    }

    @RepeatedTest(20)
    public void findsWhoALookAtEveryoneFinds(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        this.place(random);
        for (int lookup = 0; lookup < 200; ++lookup) {
            final double x = random.nextDouble(-120.0, 120.0);
            final double y = random.nextDouble(-20.0, 20.0);
            final double z = random.nextDouble(-120.0, 120.0);
            final double range = switch (random.nextInt(3)) {
                case 0 -> random.nextDouble(CLOSE);
                case 1 -> random.nextDouble(CLOSE, 200.0);
                default -> Double.POSITIVE_INFINITY;
            };
            final int counted = random.nextInt(1, 6);
            final NearbySlots near = this.near(x, z);

            ServerPlayer nearest = null;
            double best = range * range;
            final List<ServerPlayer> within = new ArrayList<>();
            for (final Standing other : this.standing) {
                final double distance = other.squaredDistance(x, y, z);
                if (distance < range * range) {
                    within.add(other.player());
                }
                if (distance < best && other.slot() % counted == 0) {
                    best = distance;
                    nearest = other.player();
                }
            }

            assertSame(nearest, this.slots.nearest(near, 0, CLOSE, x, y, z, range, player -> this.slotOf(player) % counted == 0));
            final List<ServerPlayer> found = this.slots.within(near, 0, CLOSE, x, y, z, range);
            assertEquals(within.size(), found.size());
            assertEquals(new HashSet<>(within), new HashSet<>(found));
            assertEquals(within.stream().anyMatch(player -> this.slotOf(player) % counted == 0), this.slots.anyWithin(near, 0, CLOSE, x, y, z, range, player -> this.slotOf(player) % counted == 0));
            if (range <= CLOSE) {
                final long[] marked = new long[this.slots.words()];
                this.slots.near(marked, near, 0, x, y, z, range);
                final long[] expected = new long[marked.length];
                this.slots.near(expected, x, y, z, range);
                assertArrayEquals(expected, marked);
            }
        }
    }

    private int slotOf(final ServerPlayer player) {
        for (final Standing other : this.standing) {
            if (other.player() == player) {
                return other.slot();
            }
        }
        throw new AssertionError("not in the region anymore");
    }
}
