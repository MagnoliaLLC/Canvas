package io.canvasmc.canvas.world.entities;

import io.canvasmc.canvas.world.chunk.SectionChanges;
import io.papermc.paper.threadedregions.RegionizedWorldData;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.LongFunction;
import java.util.function.LongPredicate;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.entity.decoration.GlowItemFrame;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.decoration.LeashFenceKnotEntity;
import net.minecraft.world.entity.decoration.painting.Painting;

/**
 * The entities of a region whose tick does nothing: displays, interactions and markers which stand still. They aren't ticked until
 * something happens to them, and how old they are is worked out once somebody asks. While nobody is near their chunk, they aren't
 * looked at to find out who sees them either. Frames, paintings and leash knots only look if they still hang on a block now and then,
 * and armor stands that stand around only if a block near them changed.
 */
public final class StillEntities {
    private final ReferenceOpenHashSet<Entity> entities = new ReferenceOpenHashSet<>();
    private final Long2ObjectOpenHashMap<List<BlockAttachedEntity>> checks = new Long2ObjectOpenHashMap<>(); // by the tick in which they look if they still hang on a block
    private final Long2ObjectOpenHashMap<Place> places = new Long2ObjectOpenHashMap<>(); // where armor stands are, by the sections around them
    private long ticks; // how often the entities of the region were ticked

    private final RegionizedWorldData region;
    private final Long2ObjectOpenHashMap<ReferenceOpenHashSet<Entity>> unseen = new Long2ObjectOpenHashMap<>(); // by their chunk
    private long passes; // how often changes of the entities of the region were sent
    private boolean mayBeSeen; // the region is another one than it was when they were last looked at

    public StillEntities(final RegionizedWorldData region) {
        this.region = region;
    }

    /**
     * Gets if an entity is of a kind whose tick does nothing most of the time. One that extends such a kind may do something in it
     *
     * @param entity
     *     the entity
     *
     * @return {@code true} if it does nothing by itself
     */
    public static boolean neverActs(final Entity entity) {
        final Class<?> kind = entity.getClass();
        return kind == Interaction.class || kind == Marker.class
            || kind == Display.ItemDisplay.class || kind == Display.BlockDisplay.class || kind == Display.TextDisplay.class
            || kind == ItemFrame.class || kind == GlowItemFrame.class || kind == Painting.class || kind == LeashFenceKnotEntity.class
            || kind == ArmorStand.class;
    }

    /**
     * Counts a tick of all entities of the region, before they are ticked
     */
    public void tick() {
        final long now = this.ticks + 1;
        final List<BlockAttachedEntity> checks = this.checks.remove(now);
        if (checks != null) {
            for (final BlockAttachedEntity entity : checks) {
                if (entity.canvas$checkAt != now || !this.entities.contains(entity)) {
                    continue; // something happened to it since
                }
                if (entity.survives()) {
                    entity.canvas$checkAt = now + entity.canvas$ticksBetweenChecks();
                    this.addCheck(entity);
                } else {
                    this.region.canvas$wake(entity); // finds that out itself and breaks
                }
            }
        }
        this.lookAround();
        this.ticks = now;
    }

    // stands notice which blocks near them changed, and aren't looked at while none did
    private void lookAround() {
        final SectionChanges changes = this.region.world.canvas$sectionChanges;
        List<ArmorStand> woken = null;
        for (final Long2ObjectMap.Entry<Place> entry : Long2ObjectMaps.fastIterable(this.places)) {
            final Place place = entry.getValue();
            final int count = changes.in(entry.getLongKey());
            if (count == place.changes && !place.missedSome) {
                continue;
            }

            place.changes = count;
            place.missedSome = false;
            for (final ArmorStand stand : place.stands) {
                if (!stand.canvas$sameBlocksAround()) {
                    if (woken == null) {
                        woken = new ArrayList<>();
                    }
                    woken.add(stand);
                }
            }
        }
        if (woken != null) {
            woken.forEach(this.region::canvas$wake);
        }
    }

    // those who come from another region bring the count they were last looked at with
    private void addTo(final long sections, final Collection<ArmorStand> stands, final int changes, final boolean missedSome) {
        final Place place = this.places.computeIfAbsent(sections, _ -> new Place(changes));
        place.stands.addAll(stands);
        place.missedSome |= missedSome || place.changes != changes;
    }

    /**
     * Gets if there are armor stands that aren't ticked
     *
     * @return {@code true} if there are
     */
    public boolean hasStands() {
        return !this.places.isEmpty();
    }

    private void addCheck(final BlockAttachedEntity entity) {
        this.checks.computeIfAbsent(entity.canvas$checkAt, _ -> new ArrayList<>()).add(entity);
    }

    /**
     * Stops ticking an entity, which was ticked in this tick
     *
     * @param entity
     *     the entity
     */
    public void rest(final Entity entity) {
        entity.canvas$stillSince = this.ticks;
        if (entity instanceof final BlockAttachedEntity attached) {
            attached.canvas$checkAt = this.ticks + attached.canvas$ticksToCheck();
        } else if (entity instanceof final ArmorStand stand) {
            this.addTo(stand.canvas$sections(), List.of(stand), this.region.world.canvas$sectionChanges.in(stand.canvas$sections()), false);
        }
        this.add(entity);
    }

    /**
     * Gets how often the entities of the region were ticked, which only tells something about two moments in the same region
     *
     * @return the amount of ticks
     */
    public long ticks() {
        return this.ticks;
    }

    /**
     * Adds an entity of a region this one was part of, which isn't ticked there
     *
     * @param entity
     *     the entity
     * @param from
     *     the entities of that region
     */
    public void addFrom(final Entity entity, final StillEntities from) {
        if (entity instanceof final ArmorStand stand) {
            final Place place = from.places.get(stand.canvas$sections());
            this.addTo(stand.canvas$sections(), List.of(stand), place.changes, place.missedSome);
        }
        this.add(entity);
    }

    private void add(final Entity entity) {
        this.entities.add(entity);
        if (entity instanceof final BlockAttachedEntity attached) {
            this.addCheck(attached);
        }
    }

    /**
     * Gets if an entity is among them
     *
     * @param entity
     *     the entity
     *
     * @return {@code true} if it isn't ticked
     */
    public boolean contains(final Entity entity) {
        return this.entities.contains(entity);
    }

    /**
     * Removes an entity
     *
     * @param entity
     *     the entity
     *
     * @return {@code true} if it was among them
     */
    public boolean remove(final Entity entity) {
        if (!this.entities.remove(entity)) {
            return false;
        }

        if (entity instanceof final ArmorStand stand) {
            final Place place = this.places.get(stand.canvas$sections());
            place.stands.remove(stand);
            if (place.stands.isEmpty()) {
                this.places.remove(stand.canvas$sections());
            }
        }
        return true;
    }

    /**
     * Counts that changes of all entities of the region are sent
     */
    public void countPass() {
        ++this.passes;
    }

    /**
     * Stops looking for players who see an entity, which needs that there is none near its chunk
     *
     * @param tracked
     *     the entity
     */
    public void hide(final ChunkMap.TrackedEntity tracked) {
        final Entity entity = tracked.canvas$entity();
        final long chunk = entity.chunkPosition().pack();
        tracked.canvas$hide(chunk, this.passes);
        this.unseen.computeIfAbsent(chunk, _ -> new ReferenceOpenHashSet<>()).add(entity);
        this.region.trackerEntities.remove(entity);
    }

    /**
     * Looks for players who see an entity again, if that was stopped
     *
     * @param entity
     *     the entity
     */
    public void show(final Entity entity) {
        final ChunkMap.TrackedEntity tracked = entity.moonrise$getTrackedEntity();
        if (tracked == null || !tracked.canvas$isHidden()) {
            return;
        }

        final long chunk = tracked.canvas$hiddenChunk();
        final ReferenceOpenHashSet<Entity> others = this.unseen.get(chunk);
        others.remove(entity);
        if (others.isEmpty()) {
            this.unseen.remove(chunk);
        }
        this.show(entity, tracked);
    }

    /**
     * Looks for players who see the entities of a chunk again, as there is one near it now
     *
     * @param chunk
     *     the chunk
     */
    public void show(final long chunk) {
        final ReferenceOpenHashSet<Entity> entities = this.unseen.remove(chunk);
        if (entities != null) {
            for (final Entity entity : entities) {
                this.show(entity, entity.moonrise$getTrackedEntity());
            }
        }
    }

    private void show(final Entity entity, final ChunkMap.TrackedEntity tracked) {
        tracked.canvas$show(this.passes);
        this.region.trackerEntities.add(entity);
    }

    /**
     * Shows those which came near a player because regions merged or split
     *
     * @param isNear
     *     if a player is near a chunk
     */
    public void showNear(final LongPredicate isNear) {
        if (!this.mayBeSeen) {
            return;
        }

        this.mayBeSeen = false;
        final LongArrayList near = new LongArrayList();
        for (final long chunk : this.unseen.keySet()) {
            if (isNear.test(chunk)) {
                near.add(chunk);
            }
        }
        for (int i = 0; i < near.size(); ++i) {
            this.show(near.getLong(i));
        }
    }

    /**
     * Takes those of a region that becomes part of this one
     *
     * @param from
     *     the entities of the other region
     */
    public void merge(final StillEntities from) {
        for (final Entity entity : from.entities) {
            entity.canvas$stillSince += this.ticks - from.ticks;
            if (entity instanceof final BlockAttachedEntity attached) {
                attached.canvas$checkAt += this.ticks - from.ticks;
            }
            this.add(entity);
        }
        for (final Long2ObjectMap.Entry<Place> entry : from.places.long2ObjectEntrySet()) {
            final Place place = entry.getValue();
            this.addTo(entry.getLongKey(), place.stands, place.changes, place.missedSome);
        }
        for (final Long2ObjectMap.Entry<ReferenceOpenHashSet<Entity>> entry : from.unseen.long2ObjectEntrySet()) {
            for (final Entity entity : entry.getValue()) {
                entity.moonrise$getTrackedEntity().canvas$moveHidden(this.passes - from.passes);
            }
            this.unseen.put(entry.getLongKey(), entry.getValue());
        }
        this.mayBeSeen = true;
    }

    /**
     * Gives those nobody is near to the regions this one is split into
     *
     * @param regions
     *     the region of a chunk
     */
    public void splitUnseen(final LongFunction<StillEntities> regions) {
        for (final Long2ObjectMap.Entry<ReferenceOpenHashSet<Entity>> entry : this.unseen.long2ObjectEntrySet()) {
            regions.apply(entry.getLongKey()).unseen.put(entry.getLongKey(), entry.getValue());
        }
    }

    /**
     * Goes on counting where the region this one was part of stopped
     *
     * @param from
     *     the entities of that region
     */
    public void continueFrom(final StillEntities from) {
        this.ticks = from.ticks;
        this.passes = from.passes;
        this.mayBeSeen = true;
    }

    private static final class Place {
        private final ReferenceOpenHashSet<ArmorStand> stands = new ReferenceOpenHashSet<>();
        private int changes; // of the blocks when they were last looked at
        private boolean missedSome;

        private Place(final int changes) {
            this.changes = changes;
        }
    }
}
