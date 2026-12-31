package io.canvasmc.canvas.world.entities;

import java.util.concurrent.atomic.AtomicIntegerArray;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;

/**
 * How many entities touch each small column of a world, so one with nobody else in its columns doesn't look for whom it
 * touches.
 *
 * @implNote Columns far apart share a count, so an entity may seem to have company when it has none, never the other way
 *     around. Counts are changed atomically, as those sharing one may be in other regions.
 */
public final class CrowdedCells {
    /** The columns of something that isn't counted */
    public static final int NOWHERE = -1;

    private static final int CELL_SHIFT = 2;
    private static final int SIDE_SHIFT = 8;
    private static final int SIDE_MASK = (1 << SIDE_SHIFT) - 1;
    private static final int WIDEST = (1 << 7) - 1;

    private final AtomicIntegerArray counts = new AtomicIntegerArray(1 << SIDE_SHIFT * 2);

    /**
     * Gets the columns a box touches
     *
     * @param box
     *     the box, at most 64 blocks wide
     *
     * @return where they are in the table, and how many more there are to each side
     */
    public static int of(final AABB box) {
        final int minX = Mth.floor(box.minX) >> CELL_SHIFT;
        final int minZ = Mth.floor(box.minZ) >> CELL_SHIFT;
        final int moreX = Math.min((Mth.floor(box.maxX) >> CELL_SHIFT) - minX, WIDEST);
        final int moreZ = Math.min((Mth.floor(box.maxZ) >> CELL_SHIFT) - minZ, WIDEST);
        return minX & SIDE_MASK | (minZ & SIDE_MASK) << SIDE_SHIFT | moreX << SIDE_SHIFT * 2 | moreZ << SIDE_SHIFT * 3;
    }

    /**
     * Counts something in or out
     *
     * @param cells
     *     the columns it touches
     * @param change
     *     {@code 1} if it does now, {@code -1} if it no longer does
     */
    public void count(final int cells, final int change) {
        final int moreX = cells >>> SIDE_SHIFT * 2 & SIDE_MASK;
        final int moreZ = cells >>> SIDE_SHIFT * 3;
        for (int z = 0; z <= moreZ; ++z) {
            for (int x = 0; x <= moreX; ++x) {
                this.counts.getAndAdd(index(cells, x, z), change);
            }
        }
    }

    /**
     * Gets if something counted has its columns to itself
     *
     * @param cells
     *     the columns it touches
     *
     * @return {@code true} if nothing else counted touches them, {@code false} if something may
     */
    public boolean isAlone(final int cells) {
        final int moreX = cells >>> SIDE_SHIFT * 2 & SIDE_MASK;
        final int moreZ = cells >>> SIDE_SHIFT * 3;
        for (int z = 0; z <= moreZ; ++z) {
            for (int x = 0; x <= moreX; ++x) {
                if (this.counts.getPlain(index(cells, x, z)) != 1) {
                    return false;
                }
            }
        }

        return true;
    }

    private static int index(final int cells, final int x, final int z) {
        return (cells & SIDE_MASK) + x & SIDE_MASK | ((cells >>> SIDE_SHIFT & SIDE_MASK) + z & SIDE_MASK) << SIDE_SHIFT;
    }
}
