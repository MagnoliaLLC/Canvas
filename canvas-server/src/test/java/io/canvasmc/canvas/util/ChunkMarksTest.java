package io.canvasmc.canvas.util;

import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that no chunk counts as marked that was not, wherever it is.
 */
@Normal
public class ChunkMarksTest {

    @Test
    public void nothingIsMarkedAtFirst() {
        final ChunkMarks marks = new ChunkMarks();
        for (int chunkX = -40; chunkX <= 40; ++chunkX) {
            for (int chunkZ = -40; chunkZ <= 40; ++chunkZ) {
                assertFalse(marks.isMarked(chunkX, chunkZ));
            }
        }
    }

    @Test
    public void onlyTheMarkedOneIsMarked() {
        final ChunkMarks marks = new ChunkMarks();
        marks.mark(-3, 7);
        for (int chunkX = -70; chunkX <= 70; ++chunkX) {
            for (int chunkZ = -70; chunkZ <= 70; ++chunkZ) {
                assertTrue(marks.isMarked(chunkX, chunkZ) == (chunkX == -3 && chunkZ == 7));
            }
        }
    }

    @Test
    public void theLastOfTwoKeepsTheirPlace() {
        final ChunkMarks marks = new ChunkMarks();
        marks.mark(1, 1);
        marks.mark(1 + 32, 1);
        assertFalse(marks.isMarked(1, 1));
        assertTrue(marks.isMarked(1 + 32, 1));
    }

    @Test
    public void clearingForgetsThemAll() {
        final ChunkMarks marks = new ChunkMarks();
        marks.mark(5, -5);
        marks.clear();
        assertFalse(marks.isMarked(5, -5));
    }
}
