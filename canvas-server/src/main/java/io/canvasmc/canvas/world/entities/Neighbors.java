package io.canvasmc.canvas.world.entities;

import java.util.AbstractList;
import java.util.Arrays;
import java.util.List;
import java.util.RandomAccess;
import java.util.function.Predicate;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;

/**
 * Everyone living around a mob when it looked, the nearest first. Who is in it and how far they are is settled then, while
 * their order is only made once somebody reads it: most of those who ask want nobody, one of a few kinds or the nearest.
 */
public final class Neighbors extends AbstractList<LivingEntity> implements RandomAccess {
    private static final Neighbors NOBODY = new Neighbors(new Entity[0], new double[0], null, new EntityKind[0]);
    private static final int INSERTION_SORT_LIMIT = 48;
    // looking for the nearest this often costs about what ordering them does
    private static final int SEARCH_LIMIT = 6;

    private @Nullable Entity[] entities;
    private double[] distances;
    private short @Nullable [] kindAt; // in the kinds below, null while there is only one
    private EntityKind[] kinds;
    private int size;
    private int searches;
    private boolean ordered;

    private Neighbors(final @Nullable Entity[] entities, final double[] distances, final short @Nullable [] kindAt, final EntityKind[] kinds) {
        this.entities = entities;
        this.distances = distances;
        this.kindAt = kindAt;
        this.kinds = kinds;
        this.size = entities.length;
    }

    /**
     * Creates a list with nobody in it yet
     *
     * @param expected
     *     about how many there will be
     */
    public Neighbors(final int expected) {
        this(new Entity[expected], new double[expected], null, NOBODY.kinds);
        this.size = 0;
    }

    /**
     * Adds everyone alive who touches the box, which is only done before anyone reads this
     *
     * @param body
     *     who looks, and is never added
     * @param box
     *     the box
     * @param storage
     *     the living entities to look through
     * @param places
     *     where each of them is in the boxes
     * @param count
     *     how many of them there are
     * @param boxes
     *     what is known about them
     */
    public void addAll(final LivingEntity body, final AABB box, final Entity[] storage, final int[] places, final int count, final EntityBoxes boxes) {
        final long columns = boxes.columnsOf(box);
        final double x = body.getX();
        final double y = body.getY();
        final double z = body.getZ();
        EntityKind lastKind = null;
        short lastIndex = 0;

        for (int i = 0; i < count; ++i) {
            final int place = places[i];
            if (!boxes.intersects(place, box, columns)) {
                continue;
            }

            final Entity entity = storage[i];
            final byte life = boxes.lifeAt(place);
            if (entity == body || life == EntityBoxes.DEAD || life == EntityBoxes.UNTOLD && !entity.isAlive()) {
                continue;
            }

            final EntityKind kind = boxes.kindAt(place);
            if (kind != lastKind) {
                lastKind = kind;
                lastIndex = this.indexOf(kind);
            }
            this.add(entity, boxes.distanceToSqr(place, x, y, z), lastIndex);
        }
    }

    private void add(final Entity entity, final double distance, final short kind) {
        final int index = this.size++;
        if (index == this.entities.length) {
            final int capacity = Math.max(index + (index >> 1), 4);
            this.entities = Arrays.copyOf(this.entities, capacity);
            this.distances = Arrays.copyOf(this.distances, capacity);
            if (this.kindAt != null) {
                this.kindAt = Arrays.copyOf(this.kindAt, capacity);
            }
        }
        this.entities[index] = entity;
        this.distances[index] = distance;
        if (this.kindAt != null) {
            this.kindAt[index] = kind;
        }
    }

    private short indexOf(final EntityKind kind) {
        for (int i = 0; i < this.kinds.length; ++i) {
            if (this.kinds[i] == kind) {
                return (short) i;
            }
        }

        final int index = this.kinds.length;
        this.kinds = Arrays.copyOf(this.kinds, index + 1);
        this.kinds[index] = kind;
        if (index == 1) {
            this.kindAt = new short[this.entities.length];
        }
        return (short) index;
    }

    /**
     * Gets those of some kinds
     *
     * @param wanted
     *     tells the kinds
     *
     * @return the ones of them, in the same order
     */
    public Neighbors ofKinds(final Predicate<EntityKind> wanted) {
        final boolean[] matches = new boolean[this.kinds.length];
        int matching = 0;
        for (int i = 0; i < matches.length; ++i) {
            matches[i] = wanted.test(this.kinds[i]);
            matching += matches[i] ? 1 : 0;
        }
        if (matching == 0) {
            return NOBODY;
        }
        if (matching == matches.length || this.kindAt == null) {
            return this;
        }

        int found = 0;
        for (int i = 0; i < this.size; ++i) {
            found += matches[this.kindAt[i]] ? 1 : 0;
        }
        if (found == 0) {
            return NOBODY;
        }

        final @Nullable Entity[] entities = new Entity[found];
        final double[] distances = new double[found];
        final short[] kindAt = new short[found];
        for (int i = 0, next = 0; next < found; ++i) {
            if (matches[this.kindAt[i]]) {
                entities[next] = this.entities[i];
                distances[next] = this.distances[i];
                kindAt[next++] = this.kindAt[i];
            }
        }
        final Neighbors neighbors = new Neighbors(entities, distances, kindAt, this.kinds);
        neighbors.ordered = this.ordered;
        return neighbors;
    }

    /**
     * Gets those of some kinds out of what a mob remembers
     *
     * @param remembered
     *     everyone living it found
     * @param wanted
     *     tells the kinds
     *
     * @return the ones of them in the same order, at least
     */
    public static List<LivingEntity> ofKinds(final List<LivingEntity> remembered, final Predicate<EntityKind> wanted) {
        return remembered instanceof final Neighbors neighbors ? neighbors.ofKinds(wanted) : remembered;
    }

    /**
     * Gets the nearest one of some kinds who passes out of what a mob remembers
     *
     * @param remembered
     *     everyone living it found
     * @param wanted
     *     tells the kinds, nobody else may pass
     * @param filter
     *     tells who passes
     *
     * @return the one, or {@code null} if nobody passes
     */
    public static @Nullable LivingEntity nearest(final List<LivingEntity> remembered, final Predicate<EntityKind> wanted, final Predicate<? super LivingEntity> filter) {
        if (remembered instanceof final Neighbors neighbors) {
            return neighbors.ofKinds(wanted).nearest(filter);
        }
        for (final LivingEntity entity : remembered) {
            if (filter.test(entity)) {
                return entity;
            }
        }
        return null;
    }

    /**
     * Gets the nearest one who passes, asking them from the nearest on until somebody does
     *
     * @param filter
     *     tells who passes
     *
     * @return the one, or {@code null} if nobody passes
     */
    public @Nullable LivingEntity nearest(final Predicate<? super LivingEntity> filter) {
        int asked = 0;
        if (!this.ordered && this.size > 1) {
            double last = -1.0;
            int lastIndex = -1;
            while (!this.ordered && this.searches < SEARCH_LIMIT) {
                ++this.searches;
                final int next = this.next(last, lastIndex);
                if (next == -1) {
                    return null;
                }

                final LivingEntity entity = (LivingEntity) this.entities[next];
                last = this.distances[next];
                lastIndex = next;
                ++asked;
                if (filter.test(entity)) {
                    return entity;
                }
            }
            this.order();
        }

        for (int i = asked; i < this.size; ++i) {
            final LivingEntity entity = (LivingEntity) this.entities[i];
            if (filter.test(entity)) {
                return entity;
            }
        }
        return null;
    }

    // the one after another in the order, where those as far away as each other are in the order they were found
    private int next(final double last, final int lastIndex) {
        final double[] distances = this.distances;
        double nearest = Double.POSITIVE_INFINITY;
        int next = -1;
        for (int i = 0; i < this.size; ++i) {
            final double distance = distances[i];
            if (distance < nearest && (distance > last || distance == last && i > lastIndex)) {
                nearest = distance;
                next = i;
            }
        }
        return next;
    }

    private void order() {
        if (this.ordered) {
            return;
        }
        this.ordered = true;
        if (this.size > INSERTION_SORT_LIMIT) {
            this.orderRoughly();
        }

        final @Nullable Entity[] entities = this.entities;
        final double[] distances = this.distances;
        final short[] kindAt = this.kindAt;
        for (int i = 1; i < this.size; ++i) {
            final double distance = distances[i];
            if (distances[i - 1] <= distance) {
                continue;
            }

            final Entity entity = entities[i];
            final short kind = kindAt == null ? 0 : kindAt[i];
            int slot = i;
            for (; slot > 0 && distances[slot - 1] > distance; --slot) {
                distances[slot] = distances[slot - 1];
                entities[slot] = entities[slot - 1];
                if (kindAt != null) {
                    kindAt[slot] = kindAt[slot - 1];
                }
            }
            distances[slot] = distance;
            entities[slot] = entity;
            if (kindAt != null) {
                kindAt[slot] = kind;
            }
        }
    }

    // leaves only those next to each other whose distances are the same as a float
    private void orderRoughly() {
        final long[] keys = new long[this.size];
        for (int i = 0; i < keys.length; ++i) {
            keys[i] = (long) Float.floatToRawIntBits((float) this.distances[i]) << Integer.SIZE | i;
        }
        Arrays.sort(keys);

        final @Nullable Entity[] entities = new Entity[keys.length];
        final double[] distances = new double[keys.length];
        final short[] kindAt = this.kindAt == null ? null : new short[keys.length];
        for (int i = 0; i < keys.length; ++i) {
            final int from = (int) keys[i];
            entities[i] = this.entities[from];
            distances[i] = this.distances[from];
            if (kindAt != null) {
                kindAt[i] = this.kindAt[from];
            }
        }
        this.entities = entities;
        this.distances = distances;
        this.kindAt = kindAt;
    }

    @Override
    public LivingEntity get(final int index) {
        if (index < 0 || index >= this.size) {
            throw new IndexOutOfBoundsException(index);
        }
        this.order();
        return (LivingEntity) this.entities[index];
    }

    @Override
    public int size() {
        return this.size;
    }

    // who is in it doesn't depend on the order
    @Override
    public boolean contains(final @Nullable Object object) {
        if (!(object instanceof final Entity wanted)) {
            return false;
        }
        for (int i = 0; i < this.size; ++i) {
            if (this.entities[i] == wanted) {
                return true;
            }
        }
        for (int i = 0; i < this.size; ++i) {
            if (wanted.equals(this.entities[i])) {
                return true;
            }
        }
        return false;
    }
}
