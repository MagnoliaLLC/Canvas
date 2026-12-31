package io.canvasmc.canvas.util;

import net.minecraft.world.phys.AABB;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that no chunk counts as marked that was not, wherever it is.
 */
@Normal
public class ChunkMarksTest {
    private static final AABB SOMEBODY = new AABB(4.0, 0.0, 4.0, 5.0, 2.0, 5.0);

    @Test
    public void nothingIsMarkedAtFirst() {
        final ChunkMarks marks = new ChunkMarks();
        for (int chunkX = -40; chunkX <= 40; ++chunkX) {
            for (int chunkZ = -40; chunkZ <= 40; ++chunkZ) {
                assertFalse(marks.isMarked(chunkX, chunkZ, SOMEBODY));
            }
        }
    }

    @Test
    public void onlyTheMarkedOneIsMarked() {
        final ChunkMarks marks = new ChunkMarks();
        mark(marks, -3, 7);
        for (int chunkX = -70; chunkX <= 70; ++chunkX) {
            for (int chunkZ = -70; chunkZ <= 70; ++chunkZ) {
                assertTrue(marks.isMarked(chunkX, chunkZ, SOMEBODY) == (chunkX == -3 && chunkZ == 7));
            }
        }
    }

    @Test
    public void theLastOfTwoKeepsTheirPlace() {
        final ChunkMarks marks = new ChunkMarks();
        mark(marks, 1, 1);
        mark(marks, 1 + 32, 1);
        assertFalse(marks.isMarked(1, 1, SOMEBODY));
        assertTrue(marks.isMarked(1 + 32, 1, SOMEBODY));
    }

    @Test
    public void clearingForgetsThemAll() {
        final ChunkMarks marks = new ChunkMarks();
        mark(marks, 5, -5);
        marks.clear();
        assertFalse(marks.isMarked(5, -5, SOMEBODY));
    }

    @Test
    public void onlyThoseInTheAreaAreHeldUp() {
        final ChunkMarks marks = new ChunkMarks();
        marks.markOutside(2, 3, 32.0, 48.0, 40.0, 56.0);
        for (double x = 20.0; x <= 50.0; x += 0.5) {
            for (double z = 36.0; z <= 66.0; z += 0.5) {
                final AABB box = new AABB(x, 0.0, z, x + 1.0, 2.0, z + 1.0);
                final boolean inArea = x + 1.0 >= 32.0 && x <= 40.0 && z + 1.0 >= 48.0 && z <= 56.0;
                assertEquals(!inArea, marks.isMarked(2, 3, box));
            }
        }
    }

    @Test
    public void markingAgainForgetsTheArea() {
        final ChunkMarks marks = new ChunkMarks();
        marks.markOutside(0, 0, 0.0, 0.0, 16.0, 16.0);
        assertFalse(marks.isMarked(0, 0, SOMEBODY));
        mark(marks, 0, 0);
        assertTrue(marks.isMarked(0, 0, SOMEBODY));
    }

    private static void mark(final ChunkMarks marks, final int chunkX, final int chunkZ) {
        marks.markOutside(chunkX, chunkZ, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY);
    }
}
