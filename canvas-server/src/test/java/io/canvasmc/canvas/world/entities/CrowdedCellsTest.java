package io.canvasmc.canvas.world.entities;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import net.minecraft.world.phys.AABB;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that nothing is told it is alone while another box touches it, and that it is told so once all others left.
 */
@Normal
public class CrowdedCellsTest {

    private static final int SPREAD = 600;

    private static AABB box(final Random random) {
        final double x = random.nextInt(SPREAD) / 2.0 - SPREAD / 4.0; // on a grid, so boxes touch
        final double z = random.nextInt(SPREAD) / 2.0 - SPREAD / 4.0;
        final double width = random.nextInt(8) == 0 ? random.nextInt(40) / 2.0 : 0.6;
        return new AABB(x, 0.0, z, x + width, 1.8, z + width);
    }

    @RepeatedTest(10)
    public void findsCompanyWhereverABoxTouches(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        final CrowdedCells cells = new CrowdedCells();
        final List<AABB> placed = new ArrayList<>();
        for (int step = 0; step < 2000; ++step) {
            if (placed.size() < 60 || random.nextBoolean()) {
                final AABB box = box(random);
                placed.add(box);
                cells.count(CrowdedCells.of(box), 1);
            } else {
                cells.count(CrowdedCells.of(placed.remove(random.nextInt(placed.size()))), -1);
            }

            final AABB looking = placed.get(random.nextInt(placed.size()));
            if (placed.stream().anyMatch(other -> other != looking && other.intersects(looking))) {
                assertFalse(cells.isAlone(CrowdedCells.of(looking)), "company was missed");
            }
        }

        final AABB last = placed.removeLast();
        placed.forEach(box -> cells.count(CrowdedCells.of(box), -1));
        assertTrue(cells.isAlone(CrowdedCells.of(last)), "somebody who left is still counted");
    }
}
