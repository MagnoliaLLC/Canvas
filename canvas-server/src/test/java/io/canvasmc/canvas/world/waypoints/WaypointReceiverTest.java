package io.canvasmc.canvas.world.waypoints;

import ca.spottedleaf.moonrise.common.misc.NearbyPlayers;
import ca.spottedleaf.moonrise.patches.chunk_system.level.ChunkSystemServerLevel;
import ca.spottedleaf.moonrise.patches.chunk_system.player.RegionizedPlayerChunkLoader;
import io.canvasmc.canvas.world.entities.ViewerSlots;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundTrackedWaypointPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.waypoints.Waypoint;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;

/**
 * Checks that a player nobody is shown is left alone until that changes.
 */
@Normal
public class WaypointReceiverTest {
    private final WaypointSlots slots = new WaypointSlots();
    private final NearbyPlayers players = Mockito.mock(NearbyPlayers.class);
    private final CraftPlayer sight = Mockito.mock(CraftPlayer.class);
    private final ServerPlayer source = player(0);
    private final ServerPlayer receiver = player(1);

    private static ServerPlayer player(final int id) {
        final ServerPlayer player = Mockito.mock(ServerPlayer.class);
        final ServerLevel level = Mockito.mock(ServerLevel.class);
        player.canvas$waypointSlot = -1;
        player.canvas$viewerSlot = -1;
        player.waypointTransmitRangeCached = 6.0E7;
        player.waypointReceiveRangeCached = 6.0E7;
        player.connection = Mockito.mock(ServerGamePacketListenerImpl.class);
        Mockito.when(((ChunkSystemServerLevel) level).moonrise$getPlayerChunkLoader()).thenReturn(Mockito.mock(RegionizedPlayerChunkLoader.class));
        Mockito.when(player.level()).thenReturn(level);
        Mockito.when(player.getUUID()).thenReturn(new UUID(0L, id));
        Mockito.when(player.waypointIcon()).thenReturn(new Waypoint.Icon());
        Mockito.when(player.position()).thenReturn(Vec3.ZERO);
        Mockito.when(player.blockPosition()).thenReturn(BlockPos.ZERO);
        Mockito.when(player.chunkPosition()).thenReturn(ChunkPos.ZERO);
        Mockito.when(player.canvas$hasTicked()).thenReturn(true);
        return player;
    }

    private WaypointReceiver receive() {
        Mockito.when(this.players.canvas$viewerSlots()).thenReturn(new ViewerSlots());
        Mockito.when(this.receiver.getBukkitEntity()).thenReturn(this.sight);
        this.slots.add(this.source);
        return this.receiver.canvas$waypoints = new WaypointReceiver(this.receiver, this.slots, 4000.0);
    }

    // walks the source a block between, as only those that moved may have come into range
    private void tick(final WaypointReceiver waypoints, final int ticks) {
        for (int tick = 0; tick < ticks; ++tick) {
            this.slots.moved(this.source, 1.0, 1);
            waypoints.move();
            waypoints.tick(0, new WaypointUpdates(this.slots, this.players));
        }
    }

    private void sent(final int packets) {
        Mockito.verify(this.receiver.connection, Mockito.times(packets)).send(any());
    }

    @Test
    public void leavesASpectatorAloneUntilItChanges() {
        Mockito.when(this.sight.canSeeNMS(this.source)).thenReturn(true);
        Mockito.when(this.source.isSpectator()).thenReturn(true);
        final WaypointReceiver waypoints = this.receive();
        this.tick(waypoints, 1);
        Mockito.clearInvocations(this.sight);

        this.tick(waypoints, 50);
        Mockito.verify(this.sight, Mockito.never()).canSeeNMS(any());
        this.sent(0);

        Mockito.when(this.source.isSpectator()).thenReturn(false);
        this.slots.changed(this.source, false);
        this.tick(waypoints, 1);
        this.sent(1);
    }

    @Test
    public void leavesAHiddenPlayerAloneUntilItIsShown() {
        final WaypointReceiver waypoints = this.receive();
        this.tick(waypoints, 1);
        Mockito.clearInvocations(this.sight);

        this.tick(waypoints, 50);
        Mockito.verify(this.sight, Mockito.never()).canSeeNMS(any());
        this.sent(0);

        Mockito.when(this.sight.canSeeNMS(this.source)).thenReturn(true);
        waypoints.recheck(this.source);
        this.tick(waypoints, 1);
        this.sent(1);
    }

    @Test
    public void showsASpectatorToAPlayerThatBecomesOne() {
        Mockito.when(this.sight.canSeeNMS(this.source)).thenReturn(true);
        Mockito.when(this.source.isSpectator()).thenReturn(true);
        final WaypointReceiver waypoints = this.receive();
        this.tick(waypoints, 1);
        this.sent(0);

        Mockito.when(this.receiver.isSpectator()).thenReturn(true);
        this.tick(waypoints, 1);
        this.sent(1);
    }

    private WaypointReceiver receiveFrom(final double distance) {
        Mockito.when(this.sight.canSeeNMS(this.source)).thenReturn(true);
        this.apart(distance);
        this.receive();
        return this.receiver.canvas$waypoints = new WaypointReceiver(this.receiver, this.slots, 100.0);
    }

    private void apart(final double distance) {
        Mockito.when(this.receiver.distanceToSqr(this.source)).thenReturn(distance * distance);
        Mockito.when(this.source.distanceTo(this.receiver)).thenReturn((float) distance);
        Mockito.when(this.source.chunkPosition()).thenReturn(new ChunkPos((int) distance >> 4, 0));
    }

    @Test
    public void looksAtSomeoneFarAwayOnlyWhenItIsToldAgain() {
        final WaypointReceiver waypoints = this.receiveFrom(5000.0);
        this.tick(waypoints, 1);
        this.sent(1);

        Mockito.clearInvocations(this.receiver);
        Mockito.when(this.source.getZ()).thenReturn(5000.0);
        int told = 1;
        for (int tick = 1; tick <= 200; ++tick) {
            this.receiver.tickCount = tick;
            Mockito.when(this.receiver.getX()).thenReturn(tick * 100.0);
            this.slots.moved(this.source, 100.0, 1);
            waypoints.move();
            waypoints.tick(0, new WaypointUpdates(this.slots, this.players));
            if (tick % 20 == 0) {
                ++told;
            }
            this.sent(told);
        }
        Mockito.verify(this.receiver, Mockito.atMost(40)).distanceToSqr(this.source);
    }

    @Test
    public void restsWhileSomeoneFarAwayGoesToAndFro() {
        final WaypointReceiver waypoints = this.receiveFrom(5000.0);
        Mockito.when(this.source.getZ()).thenReturn(5000.0);
        Mockito.when(this.source.distanceToSqr(Mockito.anyDouble(), Mockito.anyDouble(), Mockito.anyDouble())).thenReturn(5000.0 * 5000.0);
        this.tick(waypoints, 1);
        this.sent(1);

        Mockito.clearInvocations(this.receiver);
        for (int tick = 1; tick <= 400; ++tick) {
            this.receiver.tickCount = tick;
            this.slots.moved(this.source, 1.0, 1);
            waypoints.move();
            waypoints.tick(0, new WaypointUpdates(this.slots, this.players));
        }
        this.sent(1);
        // it would be 20 if it was looked at whenever it may be told again
        Mockito.verify(this.receiver, Mockito.atMost(15)).distanceToSqr(this.source);
    }

    @Test
    public void showsSomeoneWhoComesCloseWithoutAWait() {
        final WaypointReceiver waypoints = this.receiveFrom(900.0);
        this.tick(waypoints, 1);
        this.sent(1);

        this.receiver.tickCount = 1;
        this.slots.moved(this.source, 100.0, 1);
        waypoints.move();
        waypoints.tick(0, new WaypointUpdates(this.slots, this.players));
        this.sent(1);

        this.receiver.tickCount = 2;
        this.apart(200.0);
        this.slots.moved(this.source, 700.0, 1);
        waypoints.move();
        waypoints.tick(0, new WaypointUpdates(this.slots, this.players));
        this.sent(2);
    }

    @Test
    public void tellsNobodyBeforeItIsCarriedOut() {
        final WaypointReceiver waypoints = this.receiveFrom(5000.0);
        Mockito.when(this.source.getZ()).thenReturn(5000.0);
        this.tick(waypoints, 1);
        this.sent(1);

        this.receiver.tickCount = 20;
        Mockito.when(this.receiver.getX()).thenReturn(1000.0);
        this.slots.moved(this.source, 1000.0, 1);
        waypoints.move();
        final WaypointLooks looks = new WaypointLooks();
        looks.endReceiver(); // of someone with nothing to be told
        waypoints.lookAhead(0, looks);
        this.sent(1);

        final WaypointUpdates updates = new WaypointUpdates(this.slots, this.players);
        waypoints.carryOut(0, looks, 0, updates);
        this.sent(1);
        waypoints.carryOut(0, looks, 1, updates);
        this.sent(2);

        looks.clear();
        waypoints.lookAhead(0, looks);
        waypoints.carryOut(0, looks, 0, updates);
        this.sent(2);
    }

    @Test
    public void looksCanBeMoreThanThereIsRoomForAtFirst() {
        final WaypointLooks looks = new WaypointLooks();
        final ClientboundTrackedWaypointPacket packet = ClientboundTrackedWaypointPacket.removeWaypoint(new UUID(0L, 0L));
        for (int receiver = 0; receiver < 100; ++receiver) {
            looks.rest(receiver, receiver, 1, 2);
            looks.tell(511 - receiver, -receiver, 3, 4, packet);
            looks.endReceiver();
        }
        for (int receiver = 0; receiver < 100; ++receiver) {
            final int look = looks.start(receiver);
            assertEquals(look + 2, looks.end(receiver));
            assertEquals(WaypointLooks.REST, looks.kind(look));
            assertEquals(receiver, looks.index(look));
            assertEquals(WaypointLooks.TELL, looks.kind(look + 1));
            assertEquals(511 - receiver, looks.index(look + 1));
            assertEquals(-receiver, looks.limit(look + 1));
            assertSame(packet, looks.takePacket(look + 1));
        }
    }
}
