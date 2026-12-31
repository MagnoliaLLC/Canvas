package io.canvasmc.canvas.world.entities;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import net.minecraft.world.phys.AABB;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Checks that a box answers the same from its place as it does itself, whatever came and left before.
 */
@Normal
public class EntityBoxesTest {

    private static final int CHUNK_X = -3;
    private static final int CHUNK_Z = 5;

    private static AABB box(final Random random) {
        if (random.nextInt(50) == 0) {
            return new AABB(Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY);
        }

        final double x = CHUNK_X * 16 - 2 + random.nextInt(40) / 2.0; // on a grid, so boxes touch, some of them outside the chunk
        final double y = random.nextInt(8) / 2.0;
        final double z = CHUNK_Z * 16 - 2 + random.nextInt(40) / 2.0;
        return new AABB(x, y, z, x + random.nextInt(4) / 2.0, y + random.nextInt(4) / 2.0, z + random.nextInt(4) / 2.0);
    }

    @RepeatedTest(10)
    public void answersWhatTheBoxItselfAnswers(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        final EntityBoxes boxes = new EntityBoxes(new CrowdedCells(), CHUNK_X, CHUNK_Z);
        final Map<Integer, AABB> placed = new HashMap<>();
        for (int step = 0; step < 3000; ++step) {
            final int action = random.nextInt(4);
            if (placed.isEmpty() || action == 0) {
                final AABB box = box(random);
                assertNull(placed.put(boxes.add(box), box), "the place was taken");
            } else {
                final int place = placed.keySet().stream().skip(random.nextInt(placed.size())).findFirst().orElseThrow();
                if (action == 1) {
                    boxes.remove(place);
                    placed.remove(place);
                } else if (action == 2) {
                    final AABB box = box(random);
                    boxes.set(place, box);
                    placed.put(place, box);
                }
            }

            final AABB searched = box(random);
            final long columns = boxes.columnsOf(searched);
            for (final Map.Entry<Integer, AABB> entry : placed.entrySet()) {
                assertEquals(entry.getValue().intersects(searched), boxes.intersects(entry.getKey(), searched));
                assertEquals(entry.getValue().intersects(searched), boxes.intersects(entry.getKey(), searched, columns));
            }
        }
    }
}
