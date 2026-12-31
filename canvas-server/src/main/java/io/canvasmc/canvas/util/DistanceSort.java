package io.canvasmc.canvas.util;

import it.unimi.dsi.fastutil.Arrays;
import it.unimi.dsi.fastutil.doubles.DoubleArrays;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrays;
import java.util.function.Predicate;
import net.minecraft.world.entity.Entity;
import org.jspecify.annotations.Nullable;

/**
 * Sorts entities by their distance to another one, measuring each distance once instead of twice per comparison.
 */
public final class DistanceSort {
    private static final int INSERTION_SORT_LIMIT = 48;
    private static final int SEARCH_LIMIT = 6;

    private DistanceSort() {
    }

    public static void sort(final ObjectArrayList<? extends Entity> list, final Entity center) {
        final Object[] entities = list.elements();
        final double[] distances = new double[list.size()];
        final boolean insert = distances.length <= INSERTION_SORT_LIMIT;
        for (int i = 0; i < distances.length; i++) {
            final Object entity = entities[i];
            final double distance = center.distanceToSqr((Entity) entity);
            int slot = i;
            for (; insert && slot > 0 && Double.compare(distances[slot - 1], distance) > 0; slot--) {
                distances[slot] = distances[slot - 1];
                entities[slot] = entities[slot - 1];
            }
            distances[slot] = distance;
            entities[slot] = entity;
        }

        if (!insert) {
            Arrays.quickSort(0, distances.length, (a, b) -> Double.compare(distances[a], distances[b]), (a, b) -> {
                DoubleArrays.swap(distances, a, b);
                ObjectArrays.swap(entities, a, b);
            });
        }
    }

    /**
     * The first one to pass in the order {@link #sort} gives, which is only made once the nearest few did not.
     */
    public static <E extends Entity> @Nullable E nearest(final ObjectArrayList<E> list, final Entity center, final Predicate<? super E> filter) {
        final double[] distances = new double[list.size()];
        for (int i = 0; i < distances.length; i++) {
            distances[i] = center.distanceToSqr(list.get(i));
        }

        for (int asked = 0; asked < SEARCH_LIMIT; asked++) {
            int nearest = -1;
            for (int i = 0; i < distances.length; i++) {
                if (distances[i] >= 0.0 && (nearest == -1 || distances[i] < distances[nearest])) {
                    nearest = i;
                }
            }
            if (nearest == -1) {
                return null;
            }
            if (filter.test(list.get(nearest))) {
                return list.get(nearest);
            }
            distances[nearest] = -1.0;
        }

        sort(list, center);
        for (int i = 0; i < distances.length; i++) {
            if (filter.test(list.get(i))) {
                return list.get(i);
            }
        }
        return null;
    }
}
