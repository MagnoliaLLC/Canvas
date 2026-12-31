package io.canvasmc.canvas.world.waypoints;

import ca.spottedleaf.moonrise.common.misc.NearbyPlayers;
import io.canvasmc.canvas.network.BroadcastLog;
import io.canvasmc.canvas.world.entities.ChunkViewers;
import io.canvasmc.canvas.world.entities.ViewerSlots;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundTrackedWaypointPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;
import org.jspecify.annotations.Nullable;

/**
 * What a region's players are told about transmitters in one tick, each written down once for all of them.
 */
public final class WaypointUpdates {
    private final WaypointSlots slots;
    private final NearbyPlayers players;
    private final ViewerSlots viewers;
    private final BroadcastLog log;
    private final @Nullable ClientboundTrackedWaypointPacket[] packets = new ClientboundTrackedWaypointPacket[WaypointSlots.PAGE_SIZE];
    private final @Nullable LivingEntity[] sources = new LivingEntity[WaypointSlots.PAGE_SIZE];
    private final int[] steps = new int[WaypointSlots.PAGE_SIZE];
    private final @Nullable ChunkViewers[] chunks = new ChunkViewers[WaypointSlots.PAGE_SIZE];
    private final long[][] receivers = new long[WaypointSlots.PAGE_SIZE][];
    private final int[] updated = new int[WaypointSlots.PAGE_SIZE];
    private int size;
    private final long[] told;
    private final long[] followed;
    private final long[] anew;
    private final WaypointLooks looks = new WaypointLooks();

    public WaypointUpdates(final WaypointSlots slots, final NearbyPlayers players) {
        this.slots = slots;
        this.players = players;
        this.viewers = players.canvas$viewerSlots();
        this.log = players.canvas$broadcasts();
        this.told = new long[this.viewers.words()];
        this.followed = new long[this.viewers.words()];
        this.anew = new long[this.viewers.words()];
    }

    ViewerSlots viewers() {
        return this.viewers;
    }

    // a word per slot for one audience at a time to work with
    long[] told() {
        return this.told;
    }

    long[] followed() {
        return this.followed;
    }

    long[] anew() {
        return this.anew;
    }

    // for one receiver at a time
    WaypointLooks looks() {
        return this.looks;
    }

    @Nullable ChunkViewers viewersOf(final ChunkPos position) {
        final NearbyPlayers.TrackedChunk chunk = this.players.getChunk(position);
        return chunk == null ? null : chunk.canvas$viewers;
    }

    /**
     * Has the player told where the source is
     *
     * @param slot
     *     the source's slot, in the page that is being updated
     * @param source
     *     the source, as the player knows it
     * @param known
     *     the {@link WaypointSlots#steps(int) steps} up to the block the player knows it at
     * @param receiver
     *     the player
     *
     * @return {@code true} if it will be told, {@code false} if the source may have to be shown to it in another way
     */
    boolean tell(final int slot, final @Nullable LivingEntity source, final int known, final ServerPlayer receiver) {
        final int index = slot & WaypointSlots.PAGE_SIZE - 1;
        if (this.packets[index] == null) {
            this.write(slot, index);
        }
        if (source == null || this.sources[index] != source) {
            return false;
        }

        final int viewer = receiver.canvas$viewerSlot;
        final ChunkViewers chunk = this.chunks[index];
        if (this.steps[index] - known > 1 && (chunk == null || (chunk.holders(viewer >>> 6) & 1L << viewer) == 0L)) {
            return false;
        }

        this.receivers[index][viewer >>> 6] |= 1L << viewer;
        return true;
    }

    /**
     * Gets the {@link WaypointSlots#steps(int) steps} up to the block the players are told
     *
     * @param slot
     *     the source's slot
     *
     * @return the steps
     */
    int steps(final int slot) {
        return this.steps[slot & WaypointSlots.PAGE_SIZE - 1];
    }

    private void write(final int slot, final int index) {
        // before the position, as one of another region may move on meanwhile
        this.steps[index] = this.slots.steps(slot);
        final LivingEntity source = this.slots.transmitter(slot);
        this.sources[index] = source;
        if (source == null) {
            return;
        }

        final BlockPos position = source.blockPosition();
        final NearbyPlayers.TrackedChunk chunk = this.players.getChunk(position);
        this.chunks[index] = chunk == null ? null : chunk.canvas$viewers;
        this.packets[index] = WaypointReceiver.positionUpdate(source, position);
        this.updated[this.size++] = index;
        if (this.receivers[index] == null || this.receivers[index].length != this.viewers.words()) {
            this.receivers[index] = new long[this.viewers.words()];
        }
    }

    /**
     * Sends what the players are to be told of the page
     */
    public void send() {
        for (int update = 0; update < this.size; ++update) {
            final int index = this.updated[update];
            this.send(this.packets[index], this.receivers[index]);
            Arrays.fill(this.receivers[index], 0L);
            this.packets[index] = null;
            this.sources[index] = null;
        }
        this.size = 0;
    }

    /**
     * Sends the packet
     *
     * @param packet
     *     the packet
     * @param receivers
     *     a word per slot with who is to get it
     */
    void send(final ClientboundTrackedWaypointPacket packet, final long[] receivers) {
        final long[] audience = this.log.audience(packet);
        if (audience == null) {
            this.sendToEach(packet, receivers);
            return;
        }

        System.arraycopy(receivers, 0, audience, 0, receivers.length);
        this.log.send(packet);
    }

    private void sendToEach(final ClientboundTrackedWaypointPacket packet, final long[] receivers) {
        for (int word = 0; word < receivers.length; ++word) {
            for (long left = receivers[word]; left != 0L; left &= left - 1L) {
                this.viewers.player((word << 6) + Long.numberOfTrailingZeros(left)).connection.send(packet);
            }
        }
    }
}
