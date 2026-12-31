package io.canvasmc.canvas.util;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import net.minecraft.world.entity.Entity;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Checks that the nearest one is the first a plain sort would have led to.
 */
@Normal
public class DistanceSortTest {

    @RepeatedTest(20)
    public void findsWhatASortWouldHaveFound(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        final Map<Entity, Double> distances = new HashMap<>();
        final ObjectArrayList<Entity> entities = new ObjectArrayList<>();
        for (int i = 0, size = random.nextInt(80); i < size; ++i) {
            final Entity entity = mock(Entity.class);
            distances.put(entity, random.nextDouble() * 1000.0);
            entities.add(entity);
        }
        final Entity center = mock(Entity.class);
        when(center.distanceToSqr(any(Entity.class))).thenAnswer(call -> distances.get(call.<Entity>getArgument(0)));

        final double nearestSeen = random.nextInt(4) == 0 ? Double.MAX_VALUE : random.nextDouble() * 1000.0;
        final Entity expected = distances.keySet().stream()
            .filter(entity -> distances.get(entity) >= nearestSeen)
            .min(Comparator.comparingDouble(distances::get))
            .orElse(null);
        assertSame(expected, DistanceSort.nearest(entities, center, entity -> distances.get(entity) >= nearestSeen));

        DistanceSort.sort(entities, center);
        assertEquals(distances.keySet().stream().sorted(Comparator.comparingDouble(distances::get)).toList(), entities);
    }
}
