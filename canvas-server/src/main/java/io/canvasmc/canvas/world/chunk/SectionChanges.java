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
     * Gets how often the blocks in a section changed
     *
     * @param index
     *     the index of the section's count
     *
     * @return the count, only good to be compared with an earlier one
     */
    public int at(final int index) {
        return this.counts.getPlain(index);
    }

    /**
     * Gets which sections something in the box may read blocks of, which are those it touches or stands on
     *
     * @param box
     *     the box, at most 64 blocks wide
     *
     * @return the sections in one number, the same one for each box around which they are the same
     */
    public static long sectionsAround(final AABB box) {
        return sectionsAround(Mth.floor(box.minX), Mth.floor(box.minY), Mth.floor(box.minZ), Mth.floor(box.maxX), Mth.floor(box.maxY), Mth.floor(box.maxZ));
    }

    /**
     * Gets which sections something in some blocks may read blocks of, which are those it touches or stands on
     *
     * @param minBlockX
     *     the lowest X coordinate of the blocks
     * @param minBlockY
     *     the lowest Y coordinate of the blocks
     * @param minBlockZ
     *     the lowest Z coordinate of the blocks
     * @param maxBlockX
     *     the highest X coordinate of the blocks, at most 64 more than the lowest one
     * @param maxBlockY
     *     the highest Y coordinate of the blocks, at most 64 more than the lowest one
     * @param maxBlockZ
     *     the highest Z coordinate of the blocks, at most 64 more than the lowest one
     *
     * @return the sections in one number, the same one for all blocks around which they are the same
     */
    public static long sectionsAround(final int minBlockX, final int minBlockY, final int minBlockZ, final int maxBlockX, final int maxBlockY, final int maxBlockZ) {
        final long minX = minBlockX - 1 >> 4;
        final long minY = minBlockY - 2 >> 4;
        final long minZ = minBlockZ - 1 >> 4;
        final long moreX = (maxBlockX + 1 >> 4) - minX;
        final long moreY = (maxBlockY + 1 >> 4) - minY;
        final long moreZ = (maxBlockZ + 1 >> 4) - minZ;
        return minX & 0x3FFFFF | (minZ & 0x3FFFFF) << 22 | (minY & 0x7FF) << 44 | moreX << 55 | moreY << 58 | moreZ << 61;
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

    /**
     * Gets the count of all of the sections, the same one as around any box that has them around it
     *
     * @param sections
     *     what {@link #sectionsAround(AABB)} gave
     *
     * @return the count, only good to be compared with an earlier one of the same sections
     */
    public int in(final long sections) {
        final int minX = (int) sections;
        final int minZ = (int) (sections >>> 22);
        final int minY = (int) (sections >>> 44);
        final int moreX = (int) (sections >>> 55) & 0x7;
        final int moreY = (int) (sections >>> 58) & 0x7;
        final int moreZ = (int) (sections >>> 61);
        int count = 0;

        for (int y = 0; y <= moreY; ++y) {
            for (int z = 0; z <= moreZ; ++z) {
                for (int x = 0; x <= moreX; ++x) {
                    count += this.counts.getPlain(index(minX + x, minY + y, minZ + z));
                }
            }
        }

        return count;
    }
}
