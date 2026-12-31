package io.canvasmc.canvas.world.block;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.pathfinder.PathType;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that a position never has another type than the last one put there, however many cells wanted its place.
 */
@Normal
public class PathTypeCellsTest {

    @RepeatedTest(6)
    public void neverKnowsAnotherType(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        final int reach = 8 << repetition.getCurrentRepetition();
        final PathType[] types = PathType.values();
        final PathTypeCells cells = new PathTypeCells();
        final Map<BlockPos, PathType> put = new HashMap<>();
        int known = 0;
        for (int step = 0; step < 200_000; ++step) {
            final BlockPos pos = new BlockPos(random.nextInt(-reach, reach), random.nextInt(-64, 320), random.nextInt(-reach, reach));
            switch (random.nextInt(8)) {
                case 0 -> {
                    cells.forget(pos.getX(), pos.getY(), pos.getZ());
                    put.remove(pos);
                    assertNull(cells.get(pos.getX(), pos.getY(), pos.getZ()));
                }
                case 1, 2, 3 -> {
                    final PathType type = types[random.nextInt(types.length)];
                    cells.put(pos.getX(), pos.getY(), pos.getZ(), type);
                    put.put(pos, type);
                    assertEquals(type, cells.get(pos.getX(), pos.getY(), pos.getZ()));
                }
                default -> {
                    final PathType type = cells.get(pos.getX(), pos.getY(), pos.getZ());
                    if (type != null) {
                        ++known;
                        assertEquals(put.get(pos), type);
                    }
                }
            }
            if (step == 150_000) {
                cells.clear();
                put.clear();
            }
        }
        assertTrue(known > 0 || reach > 64, "nothing was remembered");
    }

    private static void visit(final PathTypeCells cells, final int from, final int count) {
        for (int cell = from; cell < from + count; ++cell) {
            cells.put(cell << 2, 0, 0, PathType.WALKABLE);
        }
    }

    @Test
    public void hasNoMorePlacesThanItNeedsForLong() {
        final PathTypeCells cells = new PathTypeCells();
        final int fewest = cells.places();
        for (int minute = 0; minute < 1000; ++minute) {
            visit(cells, minute * fewest, fewest);
            cells.trim();
        }
        assertEquals(fewest, cells.places(), "a region where little is searched for long has as many as a busy one");

        for (int second = 0; second < 60; ++second) {
            visit(cells, 0, 4096);
        }
        final int most = cells.places();
        assertTrue(most >= 1024, () -> "has only " + most);
        cells.trim();
        assertEquals(most, cells.places(), "has fewer while they are needed");

        for (int minute = 0; minute < 20; ++minute) {
            cells.trim();
        }
        assertEquals(fewest, cells.places());
        assertNull(cells.get(0, 0, 0));
    }
}
