package io.canvasmc.canvas.world.waypoints;

import ca.spottedleaf.moonrise.common.misc.NearbyPlayers;
import io.canvasmc.canvas.network.BroadcastLog;
import io.canvasmc.canvas.world.entities.ViewerSlots;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundTrackedWaypointPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.waypoints.Waypoint;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;

/**
 * Checks that players are still shown a player that went to a region with fewer players.
 */
@Normal
public class WaypointAudienceTest {
    private static ServerPlayer player(final int id) {
        final ServerPlayer player = Mockito.mock(ServerPlayer.class);
        player.canvas$waypointSlot = -1;
        player.canvas$viewerSlot = -1;
        player.connection = Mockito.mock(ServerGamePacketListenerImpl.class);
        Mockito.when(player.getUUID()).thenReturn(new UUID(0L, id));
        Mockito.when(player.waypointIcon()).thenReturn(new Waypoint.Icon());
        stand(player, 0);
        return player;
    }

    private static void stand(final ServerPlayer player, final int x) {
        Mockito.when(player.blockPosition()).thenReturn(new BlockPos(x, 0, 0));
        Mockito.when(player.chunkPosition()).thenReturn(new ChunkPos(x >> 4, 0));
    }

    private static void enter(final ServerPlayer player, final ViewerSlots slots) {
        player.canvas$viewerSlot = slots.add(player);
        player.canvas$viewerSlots = slots;
    }

    private static void leave(final ServerPlayer player) {
        player.canvas$viewerSlots.remove(player.canvas$viewerSlot);
        player.canvas$viewerSlots = null;
        player.canvas$viewerSlot = -1;
    }

    @Test
    public void showsAPlayerThatCameFromALargerRegion() {
        final WaypointSlots transmitters = new WaypointSlots();
        final ServerPlayer source = player(0);
        final ServerPlayer receiver = player(1);
        transmitters.add(source);
        receiver.canvas$waypoints = Mockito.mock(WaypointReceiver.class);
        final WaypointAudience audience = new WaypointAudience(source);

        final ViewerSlots large = new ViewerSlots();
        for (int other = 0; other <= Long.SIZE; ++other) {
            enter(player(2 + other), large);
        }
        enter(source, large);
        enter(receiver, large);
        assertTrue(audience.add(receiver, source.canvas$waypointSlot, 0, true));
        audience.leave(receiver);
        leave(receiver);
        leave(source);

        final ViewerSlots small = new ViewerSlots();
        enter(source, small);
        enter(receiver, small);
        audience.changeRegion();
        assertTrue(audience.add(receiver, source.canvas$waypointSlot, 0, true));
        assertEquals(1, small.words());

        final NearbyPlayers players = Mockito.mock(NearbyPlayers.class);
        Mockito.when(players.canvas$viewerSlots()).thenReturn(small);
        Mockito.when(players.canvas$broadcasts()).thenReturn(new BroadcastLog(small));
        stand(source, 40);
        audience.tick(transmitters, new WaypointUpdates(transmitters, players));
        Mockito.verify(receiver.connection).send(any(ClientboundTrackedWaypointPacket.class));
    }
}
