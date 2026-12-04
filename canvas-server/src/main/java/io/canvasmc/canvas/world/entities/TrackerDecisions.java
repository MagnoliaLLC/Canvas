package io.canvasmc.canvas.world.entities;

import ca.spottedleaf.moonrise.common.misc.NearbyPlayers;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerPlayer;

/**
 * Holds what a region thread's tracker tick decided ahead, in parallel, about which players each tracked entity is in
 * sight of: one slot per entity and player of its view distance list, filled by {@link io.canvasmc.canvas.util.TickSlices}
 * slices that each own a run of entities, then read back on the region thread in the same order. The buffers belong to
 * the calling thread and never outlive one tracker tick.
 */
public final class TrackerDecisions {

    public static final byte UNDECIDED = 0;
    public static final byte HIDDEN = 1;
    public static final byte IN_SIGHT = 2;

    private static final ThreadLocal<TrackerDecisions> BUFFERS = ThreadLocal.withInitial(TrackerDecisions::new);
    private static final String[] SERVER_PACKAGES = {"net.minecraft.", "org.bukkit.craftbukkit.", "io.papermc.", "ca.spottedleaf.", "io.canvasmc."};
    private static final ClassValue<Boolean> SERVER_CLASSES = new ClassValue<>() {
        @Override
        protected Boolean computeValue(final Class<?> type) {
            final String name = type.getName();
            for (final String serverPackage : SERVER_PACKAGES) {
                if (name.startsWith(serverPackage)) {
                    return Boolean.TRUE;
                }
            }
            return Boolean.FALSE;
        }
    };

    private int size;
    private int[] entityIndexes = new int[64];
    private ChunkMap.TrackedEntity[] trackers = new ChunkMap.TrackedEntity[64];
    private NearbyPlayers.TrackedChunk[] chunks = new NearbyPlayers.TrackedChunk[64];
    private int[] firstSlots = new int[65];
    private boolean[] trusted = new boolean[64];
    private ServerPlayer[] players = new ServerPlayer[256];
    private double[] ranges = new double[256];
    private byte[] sights = new byte[256];

    private TrackerDecisions() {
    }

    /**
     * Returns the calling thread's buffers, emptied.
     */
    public static TrackerDecisions clear() {
        final TrackerDecisions decisions = BUFFERS.get();
        decisions.size = 0;
        return decisions;
    }

    /**
     * Returns {@code true} if the class is the server's own, so no plugin code sits behind its methods.
     */
    public static boolean isServerClass(final Class<?> type) {
        return SERVER_CLASSES.get(type);
    }

    /**
     * Adds an entity at {@code entityIndex} of the tick's tracker list, with the view distance players of
     * {@code chunk} to decide for.
     */
    public void add(final int entityIndex, final ChunkMap.TrackedEntity tracker, final NearbyPlayers.TrackedChunk chunk, final int playerCount) {
        final int entity = this.size++;
        if (entity == this.trackers.length) {
            final int capacity = entity << 1;
            this.entityIndexes = java.util.Arrays.copyOf(this.entityIndexes, capacity);
            this.trackers = java.util.Arrays.copyOf(this.trackers, capacity);
            this.chunks = java.util.Arrays.copyOf(this.chunks, capacity);
            this.firstSlots = java.util.Arrays.copyOf(this.firstSlots, capacity + 1);
            this.trusted = java.util.Arrays.copyOf(this.trusted, capacity);
        }
        this.entityIndexes[entity] = entityIndex;
        this.trackers[entity] = tracker;
        this.chunks[entity] = chunk;
        this.trusted[entity] = false;
        final int end = this.firstSlots[entity] + playerCount;
        this.firstSlots[entity + 1] = end;
        if (end > this.players.length) {
            final int capacity = Math.max(end, this.players.length << 1);
            this.players = java.util.Arrays.copyOf(this.players, capacity);
            this.ranges = java.util.Arrays.copyOf(this.ranges, capacity);
            this.sights = java.util.Arrays.copyOf(this.sights, capacity);
        }
    }

    public int size() {
        return this.size;
    }

    public int entityIndex(final int entity) {
        return this.entityIndexes[entity];
    }

    public ChunkMap.TrackedEntity tracker(final int entity) {
        return this.trackers[entity];
    }

    public NearbyPlayers.TrackedChunk chunk(final int entity) {
        return this.chunks[entity];
    }

    public int firstSlot(final int entity) {
        return this.firstSlots[entity];
    }

    public int slotCount(final int entity) {
        return this.firstSlots[entity + 1] - this.firstSlots[entity];
    }

    public boolean trusted(final int entity) {
        return this.trusted[entity];
    }

    public void trusted(final int entity, final boolean trusted) {
        this.trusted[entity] = trusted;
    }

    public ServerPlayer player(final int slot) {
        return this.players[slot];
    }

    public double range(final int slot) {
        return this.ranges[slot];
    }

    public byte sight(final int slot) {
        return this.sights[slot];
    }

    public void decide(final int slot, final ServerPlayer player, final double range, final byte sight) {
        this.players[slot] = player;
        this.ranges[slot] = range;
        this.sights[slot] = sight;
    }

    /**
     * Drops the player references left from this tick, so the buffers hold no player past it.
     */
    public void release() {
        java.util.Arrays.fill(this.players, 0, this.firstSlots[this.size], null);
        java.util.Arrays.fill(this.trackers, 0, this.size, null);
        java.util.Arrays.fill(this.chunks, 0, this.size, null);
        this.size = 0;
    }
}
