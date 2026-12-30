package io.canvasmc.canvas.util;

import it.unimi.dsi.fastutil.Arrays;
import it.unimi.dsi.fastutil.doubles.DoubleArrays;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrays;
import net.minecraft.world.entity.Entity;

/**
 * Sorts entities by their distance to another one, measuring each distance once instead of twice per comparison.
 */
public final class DistanceSort {
    private static final int INSERTION_SORT_LIMIT = 48;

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
}
