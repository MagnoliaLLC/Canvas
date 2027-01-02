package io.canvasmc.canvas.world.entities;

import ca.spottedleaf.moonrise.common.misc.NearbyPlayers;
import ca.spottedleaf.moonrise.common.util.CoordinateUtils;
import io.papermc.paper.threadedregions.RegionizedWorldData;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * The entities of a region that stand still while everybody who sees them knows how they are. Nothing looks at them until one
 * of them changes. Who sees them only changes as players move, so each player knows how far it has to go until the range of one
 * of them may end on its way, and only looks at those around it again once it went that far.
 *
 * @implNote What a player looks at is right once it did, which is for each tick in which it is told whom it sees. It only misses
 *     that an entity was parked, or that it was sent a chunk or had one taken away, which it is told.
 */
@NullMarked
public final class ParkedEntities {
    private static final NearbyPlayers.NearbyMapType VIEWED = NearbyPlayers.NearbyMapType.VIEW_DISTANCE;
    private static final double STRIDE = 8.0; // how far a player goes until it looks for whom it may get to see next
    private static final double MARGIN = 1.0E-3;
    private static final Sight[] NO_SIGHTS = new Sight[0];

    private final RegionizedWorldData region;
    private final Long2ObjectOpenHashMap<ParkedChunk> chunks = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<List<ChunkMap.TrackedEntity>> due = new Long2ObjectOpenHashMap<>(); // by the pass in which their position is sent anew
    private final List<ParkedGroup> extended = new ArrayList<>(); // those with new ones
    private final LongArrayList touchedChunks = new LongArrayList(); // what each of the players was sent or lost
    private final IntArrayList touchedSlots = new IntArrayList();
    private final List<ChunkMap.TrackedEntity> found = new ArrayList<>(); // whom each of the players sees or doesn't see anymore
    private final IntArrayList foundSlots = new IntArrayList();
    private @Nullable Sight[] sights = NO_SIGHTS;
    private @Nullable Object era;
    private ChunkMap.@Nullable TrackedEntity updated;
    private long passes; // how often changes of the entities of the region were sent

    public ParkedEntities(final RegionizedWorldData region) {
        this.region = region;
    }

    /**
     * Starts to send the changes of all entities of the region, which those take part in whose position is sent anew now
     */
    public void startPass() {
        final List<ChunkMap.TrackedEntity> due = this.due.remove(this.passes + 1L);
        if (due != null) {
            for (final ChunkMap.TrackedEntity tracked : due) {
                if (tracked.canvas$group() == null || tracked.canvas$sentAt() != this.passes + 1L) {
                    continue; // something happened to it since
                }
                tracked.canvas$sendAt(0L);
                if (tracked.canvas$hasViewers()) {
                    this.unpark(tracked);
                }
            }
        }
        ++this.passes;
    }

    /**
     * Parks an entity whose changes were sent in this pass
     *
     * @param tracked
     *     the entity
     */
    public void park(final ChunkMap.TrackedEntity tracked) {
        final Entity entity = tracked.canvas$entity();
        final int chunkX = entity.chunkPosition().x();
        final int chunkZ = entity.chunkPosition().z();
        final ParkedGroup group = this.chunks.computeIfAbsent(CoordinateUtils.getChunkKey(chunkX, chunkZ), _ -> new ParkedChunk(chunkX, chunkZ)).group(tracked);
        if (group.firstNew == group.size) {
            this.extended.add(group);
        }
        group.add(tracked);
        this.region.trackerEntities.remove(entity);

        final int passes = tracked.canvas$park(this.passes);
        if (passes != 0) {
            tracked.canvas$sendAt(this.passes + passes + 1L);
            this.due.computeIfAbsent(tracked.canvas$sentAt(), _ -> new ArrayList<>()).add(tracked);
        }
        if (tracked.canvas$isShownAnew()) {
            this.unpark(tracked); // a plugin on another thread may not have noticed yet that it is
        }
    }

    /**
     * Looks at an entity in each tick again, if it is parked
     *
     * @param entity
     *     the entity
     */
    public void unpark(final Entity entity) {
        final ChunkMap.TrackedEntity tracked = entity.moonrise$getTrackedEntity();
        if (tracked != null && tracked.canvas$group() != null) {
            this.unpark(tracked);
        }
    }

    /**
     * Looks at an entity in each tick again, as something about it changed and may do so again soon
     *
     * @param entity
     *     the entity
     */
    public void change(final Entity entity) {
        final ChunkMap.TrackedEntity tracked = entity.moonrise$getTrackedEntity();
        if (tracked != null) {
            tracked.canvas$keepBusy();
            this.unpark(entity);
        }
    }

    private void unpark(final ChunkMap.TrackedEntity tracked) {
        final ParkedGroup group = tracked.canvas$group();
        group.remove(tracked, tracked.canvas$indexInGroup());
        if (group.size == 0 && group.chunk.remove(group)) {
            this.chunks.remove(group.chunk.key());
        }
        tracked.canvas$unpark(this.passes);
        this.region.trackerEntities.add(tracked.canvas$entity());
    }

    /**
     * Looks at all entities in each tick again, as how far away they are seen may have changed
     */
    public void unparkAll() {
        this.unparkAll(false);
    }

    private void unparkAll(final boolean onlySeen) {
        final List<ChunkMap.TrackedEntity> all = new ArrayList<>();
        this.forEach(tracked -> {
            if (!onlySeen || tracked.canvas$hasViewers()) {
                all.add(tracked);
            }
        });
        all.forEach(this::unpark);
    }

    private void forEach(final Consumer<ChunkMap.TrackedEntity> action) {
        for (final ParkedChunk chunk : this.chunks.values()) {
            chunk.forEach(action);
        }
    }

    /**
     * Gets all of them
     *
     * @return a list of them, which doesn't follow changes
     */
    public List<Entity> entities() {
        final List<Entity> entities = new ArrayList<>();
        this.forEach(tracked -> entities.add(tracked.canvas$entity()));
        return entities;
    }

    /**
     * Notices that a plugin changed who sees an entity
     *
     * @param tracked
     *     the entity, which is parked
     */
    public void changedViewers(final ChunkMap.TrackedEntity tracked) {
        if (tracked != this.updated) {
            this.unpark(tracked);
        }
    }

    /**
     * Notices that a player was sent a chunk or had it taken away, or that it starts or stops to be near enough to see what is in it
     *
     * @param slot
     *     the player's slot
     * @param chunkX
     *     the chunk's x coordinate
     * @param chunkZ
     *     the chunk's z coordinate
     */
    public void touch(final int slot, final int chunkX, final int chunkZ) {
        if (!this.chunks.isEmpty()) {
            this.touchedSlots.add(slot);
            this.touchedChunks.add(CoordinateUtils.getChunkKey(chunkX, chunkZ));
        }
    }

    /**
     * Lets a player look at everything near it, as it may have been sent or have lost any chunk
     *
     * @param slot
     *     the player's slot
     */
    public void lookAnew(final int slot) {
        if (slot < this.sights.length) {
            this.sights[slot] = null;
        }
    }

    /**
     * Takes all entities from a player who leaves
     *
     * @param player
     *     the player
     * @param slots
     *     the region's players
     */
    public void leave(final ServerPlayer player, final ViewerSlots slots) {
        final int slot = player.canvas$viewerSlot;
        final List<ChunkMap.TrackedEntity> seen = new ArrayList<>();
        final Consumer<ChunkMap.TrackedEntity> add = tracked -> {
            if (tracked.canvas$mayShowTo(player, slots)) {
                seen.add(tracked);
            }
        };
        final Sight sight = slots.holds(slot, player) && this.era == slots.era() && slot < this.sights.length ? this.sights[slot] : null;
        if (sight == null || sight.player != player) {
            this.forEach(add);
        } else {
            this.forEachAround(sight, chunk -> chunk.forEach(add));
            this.sights[slot] = null;
        }
        for (final ChunkMap.TrackedEntity tracked : seen) {
            if (tracked.canvas$group() != null) {
                this.update(tracked, () -> tracked.removePlayer(player));
            }
        }
    }

    // the chunks it was near when it last looked, nothing it sees is anywhere else
    private void forEachAround(final Sight sight, final Consumer<ParkedChunk> action) {
        final int width = 2 * sight.viewDistance + 1;
        if (width <= 0) {
            return;
        }

        if (this.chunks.size() < width * width) {
            for (final ParkedChunk chunk : this.chunks.values()) {
                if (Math.abs(chunk.x - sight.chunkX) <= sight.viewDistance && Math.abs(chunk.z - sight.chunkZ) <= sight.viewDistance) {
                    action.accept(chunk);
                }
            }
            return;
        }

        for (int x = sight.chunkX - sight.viewDistance; x <= sight.chunkX + sight.viewDistance; ++x) {
            for (int z = sight.chunkZ - sight.viewDistance; z <= sight.chunkZ + sight.viewDistance; ++z) {
                final ParkedChunk chunk = this.chunks.get(CoordinateUtils.getChunkKey(x, z));
                if (chunk != null) {
                    action.accept(chunk);
                }
            }
        }
    }

    private void update(final ChunkMap.TrackedEntity tracked, final Runnable update) {
        final int changes = tracked.canvas$viewerChanges();
        this.updated = tracked;
        try {
            update.run();
        } finally {
            this.updated = null;
        }
        // a plugin that is told about it may change something else
        if (tracked.canvas$group() != null && (tracked.canvas$viewerChanges() - changes > 1 || !tracked.canvas$staysParked(this.region.getNearbyPlayers().canvas$viewerSlots()))) {
            this.unpark(tracked);
        }
    }

    /**
     * Finds out who sees which of them now, after the players were placed
     *
     * @param nearby
     *     the players of the region
     * @param followsY
     *     whether some are only seen from a certain height
     */
    public void look(final NearbyPlayers nearby, final boolean followsY) {
        final ViewerSlots slots = nearby.canvas$viewerSlots();
        if (this.era != slots.era()) {
            // some player left without anything being taken from it
            this.era = slots.era();
            this.sights = NO_SIGHTS;
            this.unparkAll(true);
        }

        if (this.chunks.isEmpty()) {
            this.sights = NO_SIGHTS;
        } else {
            if (this.sights.length < slots.size()) {
                this.sights = Arrays.copyOf(this.sights, slots.words() * Long.SIZE);
            }
            for (int slot = 0; slot < slots.size(); ++slot) {
                this.follow(nearby, slots, slot, followsY);
            }
            this.lookAtTouched(nearby, slots);
            this.lookAtNew(nearby, slots);
        }
        this.touchedChunks.clear();
        this.touchedSlots.clear();
        this.extended.clear();

        for (int i = 0; i < this.found.size(); ++i) {
            final ChunkMap.TrackedEntity tracked = this.found.get(i);
            final int slot = this.foundSlots.getInt(i);
            if (tracked.canvas$group() != null) {
                this.update(tracked, () -> tracked.canvas$updateViewer(slots, slot));
            }
            final Sight sight = this.sights[slot];
            if (sight != null && !sight.isAt(slots, slot)) {
                this.sights[slot] = null; // a plugin moved it meanwhile
            }
        }
        this.found.clear();
        this.foundSlots.clear();
    }

    private void follow(final NearbyPlayers nearby, final ViewerSlots slots, final int slot, final boolean followsY) {
        final ServerPlayer player = slots.player(slot);
        if (player == null) {
            this.sights[slot] = null;
            return;
        }

        Sight sight = this.sights[slot];
        final boolean anew = sight == null || sight.player != player || sight.viewRange != slots.viewRange(slot) || sight.reach != slots.reach(slot) || sight.present != slots.isPresent(slot);
        if (anew) {
            this.sights[slot] = sight = new Sight(player, slots.viewRange(slot), slots.reach(slot), slots.isPresent(slot));
        }

        final NearbyAreas areas = nearby.canvas$areas();
        sight.chunkX = areas.centerX(slot);
        sight.chunkZ = areas.centerZ(slot);
        sight.viewDistance = areas.reach(slot, VIEWED.ordinal());

        final double dx = slots.x(slot) - sight.x;
        final double dy = followsY ? slots.y(slot) - sight.y : 0.0;
        final double dz = slots.z(slot) - sight.z;
        sight.x = slots.x(slot);
        sight.y = slots.y(slot);
        sight.z = slots.z(slot);
        if (!anew && dx == 0.0 && dy == 0.0 && dz == 0.0) {
            return;
        }

        sight.travelled = anew ? Double.POSITIVE_INFINITY : sight.travelled + Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (sight.travelled > STRIDE) {
            this.lookAround(nearby, slots, slot, sight);
            return;
        }

        for (int i = sight.size - 1; i >= 0; --i) {
            if (sight.limits[i] > sight.travelled) {
                continue;
            }

            final double distance = this.lookAt(nearby, slots, slot, sight, sight.groups[i], 0, sight.travelled - sight.lookedAt[i]);
            if (sight.travelled + distance > STRIDE + MARGIN) {
                sight.remove(i);
            } else {
                sight.set(i, distance);
            }
        }
    }

    private void lookAround(final NearbyPlayers nearby, final ViewerSlots slots, final int slot, final Sight sight) {
        final double travelled = sight.travelled;
        sight.travelled = 0.0;
        sight.clear();
        this.forEachAround(sight, chunk -> {
            for (final ParkedGroup group : chunk.groups) {
                if (group.mayEndNear(sight.x, sight.y, sight.z, sight.viewRange, sight.reach, Math.max(travelled, STRIDE) + MARGIN)) {
                    final double distance = this.lookAt(nearby, slots, slot, sight, group, 0, travelled);
                    if (distance <= STRIDE + MARGIN) {
                        sight.add(group, distance);
                    }
                }
            }
        });
    }

    private void lookAtTouched(final NearbyPlayers nearby, final ViewerSlots slots) {
        for (int i = 0; i < this.touchedSlots.size(); ++i) {
            final ParkedChunk chunk = this.chunks.get(this.touchedChunks.getLong(i));
            if (chunk != null) {
                for (final ParkedGroup group : chunk.groups) {
                    this.lookAtMore(nearby, slots, this.touchedSlots.getInt(i), group, 0);
                }
            }
        }
    }

    private void lookAtNew(final NearbyPlayers nearby, final ViewerSlots slots) {
        for (final ParkedGroup group : this.extended) {
            final int firstNew = group.firstNew;
            group.firstNew = group.size;
            if (firstNew == group.size) {
                continue;
            }

            final NearbyPlayers.TrackedChunk tracked = group.chunk.tracked(nearby);
            for (int word = 0; word < slots.words(); ++word) {
                final long near = tracked == null ? 0L : tracked.canvas$near(VIEWED, word);
                for (long left = near; left != 0L; left &= left - 1L) {
                    final int slot = (word << 6) + Long.numberOfTrailingZeros(left);
                    this.lookAtMore(nearby, slots, slot, group, firstNew);
                }
                for (int i = firstNew; i < group.size; ++i) {
                    for (long left = group.tracked[i].canvas$shownTo(slots, word) & ~near; left != 0L; left &= left - 1L) {
                        this.find(group.tracked[i], (word << 6) + Long.numberOfTrailingZeros(left));
                    }
                }
            }
        }
    }

    private void lookAtMore(final NearbyPlayers nearby, final ViewerSlots slots, final int slot, final ParkedGroup group, final int from) {
        final Sight sight = this.sights[slot];
        if (sight == null) {
            return; // it left
        }

        final double distance = this.lookAt(nearby, slots, slot, sight, group, from, Double.POSITIVE_INFINITY);
        if (sight.travelled + distance <= STRIDE + MARGIN) {
            sight.lower(group, distance);
        }
    }

    /**
     * Finds those the player sees and didn't before, and the other way around
     *
     * @param from
     *     the first one to look at
     * @param travelled
     *     how far the player went since it last looked at them, if that is all that happened
     *
     * @return how far the player has to go at least until it has to look at them again
     */
    private double lookAt(final NearbyPlayers nearby, final ViewerSlots slots, final int slot, final Sight sight, final ParkedGroup group, final int from, final double travelled) {
        double least = Double.POSITIVE_INFINITY;
        for (int i = from; i < group.size; ++i) {
            final double range = group.range(sight.viewRange, sight.reach, group.width[i]);
            final double dx = sight.x - group.x[i];
            final double dz = sight.z - group.z[i];
            final double distance = Math.min(
                Math.abs(Math.sqrt(dx * dx + dz * dz) - range),
                Math.abs(Math.abs(sight.y - group.y[i]) - group.rangeY)
            );
            if (distance <= travelled + MARGIN) {
                final boolean sees = group.chunk.isSeenBy(nearby, slots, slot) && slots.inRange(slot, group.x[i], group.y[i], group.z[i], range, group.rangeY);
                if (sees != ((group.tracked[i].canvas$shownTo(slots, slot >>> 6) & 1L << slot) != 0L)) {
                    this.find(group.tracked[i], slot);
                }
            }
            least = Math.min(least, distance);
        }
        return least;
    }

    private void find(final ChunkMap.TrackedEntity tracked, final int slot) {
        this.found.add(tracked);
        this.foundSlots.add(slot);
    }

    /**
     * Takes those of a region that becomes part of this one
     *
     * @param from
     *     the entities of the other region
     */
    public void merge(final ParkedEntities from) {
        from.unparkAll(true); // each of its players gets another slot
        for (final ParkedChunk chunk : from.chunks.values()) {
            chunk.forEach(tracked -> tracked.canvas$moveParked(this.passes - from.passes));
            this.addNew(chunk);
        }
    }

    /**
     * Gives them to the regions this one is split into, before the other entities are given to them
     *
     * @param regions
     *     the region of a chunk
     */
    public void split(final Regions regions) {
        this.unparkAll(true);
        for (final ParkedChunk chunk : this.chunks.values()) {
            chunk.forEach(tracked -> tracked.canvas$moveParked(0L));
            regions.at(chunk.x, chunk.z).addNew(chunk);
        }
    }

    private void addNew(final ParkedChunk chunk) {
        for (final ParkedGroup group : chunk.groups) {
            group.firstNew = 0;
            this.extended.add(group);
        }
        this.chunks.put(chunk.key(), chunk);
    }

    /**
     * Goes on counting where the region this one was part of stopped
     *
     * @param from
     *     the entities of that region
     */
    public void continueFrom(final ParkedEntities from) {
        this.passes = from.passes;
    }

    /**
     * Finds the region a chunk is in
     */
    @FunctionalInterface
    public interface Regions {
        ParkedEntities at(int chunkX, int chunkZ);
    }

    /**
     * The parked entities of a chunk
     */
    static final class ParkedChunk {
        private final int x;
        private final int z;
        private final List<ParkedGroup> groups = new ArrayList<>(2);
        private NearbyPlayers.@Nullable TrackedChunk tracked;

        private ParkedChunk(final int x, final int z) {
            this.x = x;
            this.z = z;
        }

        private long key() {
            return CoordinateUtils.getChunkKey(this.x, this.z);
        }

        private ParkedGroup group(final ChunkMap.TrackedEntity tracked) {
            final int range = tracked.canvas$parkedRange();
            final double rangeY = tracked.canvas$rangeY();
            final boolean reached = tracked.canvas$entity() instanceof net.minecraft.world.entity.Interaction;
            for (final ParkedGroup group : this.groups) {
                if (group.range == range && group.rangeY == rangeY && group.reached == reached) {
                    return group;
                }
            }

            final ParkedGroup group = new ParkedGroup(this, range, rangeY, reached);
            this.groups.add(group);
            return group;
        }

        private boolean remove(final ParkedGroup group) {
            this.groups.remove(group);
            return this.groups.isEmpty();
        }

        private void forEach(final Consumer<ChunkMap.TrackedEntity> action) {
            for (final ParkedGroup group : this.groups) {
                for (int i = 0; i < group.size; ++i) {
                    action.accept(group.tracked[i]);
                }
            }
        }

        private NearbyPlayers.@Nullable TrackedChunk tracked(final NearbyPlayers nearby) {
            if (this.tracked == null || this.tracked.canvas$isRemoved() || !this.tracked.canvas$isOf(nearby)) {
                this.tracked = nearby.getChunk(this.x, this.z);
            }
            return this.tracked;
        }

        private boolean isSeenBy(final NearbyPlayers nearby, final ViewerSlots slots, final int slot) {
            final NearbyPlayers.TrackedChunk tracked = this.tracked(nearby);
            return tracked != null && (tracked.canvas$viewers.sent(slot >>> 6) & slots.present(slot >>> 6) & 1L << slot) != 0L;
        }
    }

    /**
     * Where a player was when it last looked, and how far it has to go from there until it may see one of a group more or less
     */
    private static final class Sight {
        private static final int INITIAL_SIZE = 16;

        private final ServerPlayer player;
        private final double viewRange;
        private final double reach;
        private final boolean present;
        private double x;
        private double y;
        private double z;
        private int chunkX;
        private int chunkZ;
        private int viewDistance;
        private double travelled; // since it looked for the groups below
        private @Nullable ParkedGroup[] groups = new ParkedGroup[INITIAL_SIZE];
        private double[] lookedAt = new double[INITIAL_SIZE]; // how far it was when it did
        private double[] limits = new double[INITIAL_SIZE];
        private int size;

        private Sight(final ServerPlayer player, final double viewRange, final double reach, final boolean present) {
            this.player = player;
            this.viewRange = viewRange;
            this.reach = reach;
            this.present = present;
        }

        private boolean isAt(final ViewerSlots slots, final int slot) {
            return slots.x(slot) == this.x && slots.y(slot) == this.y && slots.z(slot) == this.z;
        }

        private void add(final ParkedGroup group, final double distance) {
            if (this.size == this.groups.length) {
                this.groups = Arrays.copyOf(this.groups, this.size << 1);
                this.lookedAt = Arrays.copyOf(this.lookedAt, this.size << 1);
                this.limits = Arrays.copyOf(this.limits, this.size << 1);
            }

            this.groups[this.size] = group;
            this.set(this.size++, distance);
        }

        private void set(final int index, final double distance) {
            this.lookedAt[index] = this.travelled;
            this.limits[index] = this.travelled + distance - MARGIN;
        }

        // some of the group were looked at, what is known about the others stays
        private void lower(final ParkedGroup group, final double distance) {
            for (int i = 0; i < this.size; ++i) {
                if (this.groups[i] == group) {
                    this.limits[i] = Math.min(this.limits[i], this.travelled + distance - MARGIN);
                    return;
                }
            }
            this.add(group, distance);
        }

        private void remove(final int index) {
            final int last = --this.size;
            this.groups[index] = this.groups[last];
            this.lookedAt[index] = this.lookedAt[last];
            this.limits[index] = this.limits[last];
            this.groups[last] = null;
        }

        private void clear() {
            Arrays.fill(this.groups, 0, this.size, null);
            this.size = 0;
        }
    }
}
