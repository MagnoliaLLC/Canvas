package io.canvasmc.canvas.world.waypoints;

import ca.spottedleaf.moonrise.common.misc.NearbyPlayers;
import ca.spottedleaf.moonrise.patches.chunk_system.level.ChunkSystemServerLevel;
import ca.spottedleaf.moonrise.patches.chunk_system.player.RegionizedPlayerChunkLoader;
import io.canvasmc.canvas.world.entities.ViewerSlots;
import java.util.UUID;
import net.minecraft.core.BlockPos;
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
}
