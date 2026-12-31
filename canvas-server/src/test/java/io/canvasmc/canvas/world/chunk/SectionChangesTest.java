package io.canvasmc.canvas.world.chunk;

import java.util.Random;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * Checks that no change next to a box goes by unnoticed, wherever in the world it is.
 */
@Normal
public class SectionChangesTest {

    @RepeatedTest(4)
    public void noticesEveryChangeAround(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        final int reach = repetition.getCurrentRepetition() == 1 ? 40 : 30_000_000;
        final SectionChanges changes = new SectionChanges();
        for (int step = 0; step < 100_000; ++step) {
            final double x = random.nextDouble(-reach, reach);
            final double y = random.nextDouble(-64, 320);
            final double z = random.nextDouble(-reach, reach);
            final double width = random.nextDouble(0.1, 20.0);
            final AABB box = new AABB(x, y, z, x + width, y + random.nextDouble(0.1, 20.0), z + width);
            final int before = changes.around(box);
            assertEquals(before, changes.around(box));
            assertEquals(before, changes.in(SectionChanges.sectionsAround(box)));

            final int blockX = random.nextInt(Mth.floor(box.minX) - 1, Mth.floor(box.maxX) + 2);
            final int blockY = random.nextInt(Mth.floor(box.minY) - 2, Mth.floor(box.maxY) + 2);
            final int blockZ = random.nextInt(Mth.floor(box.minZ) - 1, Mth.floor(box.maxZ) + 2);
            changes.count(SectionChanges.index(blockX >> 4, blockY >> 4, blockZ >> 4));
            assertNotEquals(before, changes.around(box));
        }
    }
}
