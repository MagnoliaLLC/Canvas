package io.canvasmc.canvas.world.chunk;

import java.util.concurrent.atomic.AtomicIntegerArray;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;

/**
 * How often the blocks in each section of a world changed. While the count around something at rest stays the same, what it
 * read from the blocks there does too, without reading one of them.
 *
 * @implNote Sections far apart share a count, so blocks may seem to have changed when they haven't, never the other way
 *     around. Counts are only added to, atomically as those sharing one may be in other regions.
 */
public final class SectionChanges {
    private static final int SIDE_SHIFT = 5;
    private static final int SIDE_MASK = (1 << SIDE_SHIFT) - 1;

    private final AtomicIntegerArray counts = new AtomicIntegerArray(1 << SIDE_SHIFT * 3);

    /**
     * Gets where the changes of a section are counted
     *
     * @param sectionX
     *     the X coordinate of the section
     * @param sectionY
     *     the Y coordinate of the section
     * @param sectionZ
     *     the Z coordinate of the section
     *
     * @return the index of its count
     */
    public static int index(final int sectionX, final int sectionY, final int sectionZ) {
        return sectionX & SIDE_MASK | (sectionZ & SIDE_MASK) << SIDE_SHIFT | (sectionY & SIDE_MASK) << SIDE_SHIFT * 2;
    }

    /**
     * Counts a change
     *
     * @param index
     *     the index of the section's count
     */
    public void count(final int index) {
        this.counts.getAndIncrement(index);
    }

    /**
     * Gets the count of all sections something in the box may read blocks of, which are those it touches or stands on
     *
     * @param box
     *     the box
     *
     * @return the count, only good to be compared with an earlier one of the same box
     */
    public int around(final AABB box) {
        final int minX = Mth.floor(box.minX) - 1 >> 4;
        final int minY = Mth.floor(box.minY) - 2 >> 4;
        final int minZ = Mth.floor(box.minZ) - 1 >> 4;
        final int maxX = Mth.floor(box.maxX) + 1 >> 4;
        final int maxY = Mth.floor(box.maxY) + 1 >> 4;
        final int maxZ = Mth.floor(box.maxZ) + 1 >> 4;
        int count = 0;

        for (int sectionY = minY; sectionY <= maxY; ++sectionY) {
            for (int sectionZ = minZ; sectionZ <= maxZ; ++sectionZ) {
                for (int sectionX = minX; sectionX <= maxX; ++sectionX) {
                    count += this.counts.getPlain(index(sectionX, sectionY, sectionZ));
                }
            }
        }

        return count;
    }
}
