package io.canvasmc.canvas.world.entities;

import java.util.function.Predicate;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;

/**
 * Looks for the nearest entity who passes a test, without listing everyone first. Only those nearer than the one found so
 * far are asked, in the order they are stored in, so who it finds and who it asks are the same as with a list.
 *
 * @param <T>
 *     the entities looked for
 */
public final class NearestSearch<T extends Entity> {
    private final AABB box;
    private final double x;
    private final double y;
    private final double z;
    private final Predicate<EntityKind> wanted;
    private final Predicate<? super T> filter;
    private double nearestDistance = Double.POSITIVE_INFINITY;
    private @Nullable T nearest;

    /**
     * Creates a search
     *
     * @param box
     *     what an entity has to touch
     * @param x
     *     where the distance is taken from
     * @param y
     *     where the distance is taken from
     * @param z
     *     where the distance is taken from
     * @param wanted
     *     tells the kinds, nobody else may pass
     * @param filter
     *     tells who passes
     */
    public NearestSearch(final AABB box, final double x, final double y, final double z, final Predicate<EntityKind> wanted, final Predicate<? super T> filter) {
        this.box = box;
        this.x = x;
        this.y = y;
        this.z = z;
        this.wanted = wanted;
        this.filter = filter;
    }

    public AABB box() {
        return this.box;
    }

    public Predicate<EntityKind> wanted() {
        return this.wanted;
    }

    public @Nullable T nearest() {
        return this.nearest;
    }

    /**
     * Looks through some entities, all of them of the class looked for
     *
     * @param storage
     *     the entities
     * @param places
     *     where each of them is in the boxes
     * @param count
     *     how many of them there are
     * @param boxes
     *     what is known about them
     */
    @SuppressWarnings("unchecked")
    public void look(final Entity[] storage, final int[] places, final int count, final EntityBoxes boxes) {
        final long columns = boxes.columnsOf(this.box);
        EntityKind lastKind = null;
        boolean isWanted = false;

        for (int i = 0; i < count; ++i) {
            final int place = places[i];
            if (!boxes.intersects(place, this.box, columns)) {
                continue;
            }

            final double distance = boxes.distanceToSqr(place, this.x, this.y, this.z);
            if (distance >= this.nearestDistance) {
                continue;
            }

            final EntityKind kind = boxes.kindAt(place);
            if (kind != lastKind) {
                lastKind = kind;
                isWanted = this.wanted.test(kind);
            }
            if (isWanted && this.filter.test((T) storage[i])) {
                this.nearestDistance = distance;
                this.nearest = (T) storage[i];
            }
        }
    }
}
