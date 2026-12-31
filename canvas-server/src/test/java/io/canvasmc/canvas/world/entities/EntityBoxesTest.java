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

    private static AABB box(final Random random) {
        final double x = random.nextInt(16) / 2.0; // on a grid, so boxes touch
        final double y = random.nextInt(16) / 2.0;
        final double z = random.nextInt(16) / 2.0;
        return new AABB(x, y, z, x + random.nextInt(4) / 2.0, y + random.nextInt(4) / 2.0, z + random.nextInt(4) / 2.0);
    }

    @RepeatedTest(10)
    public void answersWhatTheBoxItselfAnswers(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        final EntityBoxes boxes = new EntityBoxes();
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
            for (final Map.Entry<Integer, AABB> entry : placed.entrySet()) {
                assertEquals(entry.getValue().intersects(searched), boxes.intersects(entry.getKey(), searched));
            }
        }
    }
}
