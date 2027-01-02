package io.canvasmc.canvas.world.chunk;

import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.jspecify.annotations.Nullable;

/**
 * Tells most lines of sight clear without walking along them, from what the sections they cross keep of their blocks.
 */
public final class SightLine {
    // a walk ends at most this far outside of the blocks between both ends
    static final double MARGIN = 1.0E-4;
    // looking at all blocks between two ends farther apart than this takes longer than walking
    private static final int FARTHEST = 32;

    private SightLine() {
    }

    /**
     * Gets if nothing between two positions is ever collided with. This only reads, so it is safe to ask for blocks another
     * region owns as well.
     *
     * @param level
     *     where they are
     * @param fromX
     *     the first position
     * @param fromY
     *     the first position
     * @param fromZ
     *     the first position
     * @param toX
     *     the second position
     * @param toY
     *     the second position
     * @param toZ
     *     the second position
     *
     * @return {@code true} if that is sure, {@code false} if the blocks have to be asked
     */
    public static boolean isClear(final Level level, final double fromX, final double fromY, final double fromZ,
                                  final double toX, final double toY, final double toZ) {
        final int minX = Mth.floor(Math.min(fromX, toX) - MARGIN);
        final int minY = Mth.floor(Math.min(fromY, toY) - MARGIN);
        final int minZ = Mth.floor(Math.min(fromZ, toZ) - MARGIN);
        final int maxX = Mth.floor(Math.max(fromX, toX) + MARGIN);
        final int maxY = Mth.floor(Math.max(fromY, toY) + MARGIN);
        final int maxZ = Mth.floor(Math.max(fromZ, toZ) + MARGIN);
        return !isTooFar(minX, minY, minZ, maxX, maxY, maxZ) && isEmpty(level, minX, minY, minZ, maxX, maxY, maxZ);
    }

    static boolean isTooFar(final int minX, final int minY, final int minZ, final int maxX, final int maxY, final int maxZ) {
        return maxX - minX > FARTHEST || maxY - minY > FARTHEST || maxZ - minZ > FARTHEST;
    }

    static boolean isEmpty(final Level level, final int minX, final int minY, final int minZ, final int maxX, final int maxY, final int maxZ) {
        for (int chunkZ = minZ >> 4; chunkZ <= maxZ >> 4; ++chunkZ) {
            for (int chunkX = minX >> 4; chunkX <= maxX >> 4; ++chunkX) {
                final @Nullable LevelChunk chunk = level.getChunkIfLoaded(chunkX, chunkZ);
                if (chunk == null || !isEmpty(chunk, minX - (chunkX << 4), minY, minZ - (chunkZ << 4), maxX - (chunkX << 4), maxY, maxZ - (chunkZ << 4))) {
                    return false;
                }
            }
        }

        return true;
    }

    private static boolean isEmpty(final LevelChunk chunk, final int minX, final int minY, final int minZ, final int maxX, final int maxY, final int maxZ) {
        final LevelChunkSection[] sections = chunk.getSections();
        final int bottom = chunk.getMinSectionY();
        for (int sectionY = Math.max(minY >> 4, bottom); sectionY <= maxY >> 4 && sectionY - bottom < sections.length; ++sectionY) {
            final LevelChunkSection section = sections[sectionY - bottom];
            if (section.hasOnlyAir()) {
                continue;
            }

            final @Nullable SectionShapes shapes = section.canvas$shapesIfTold();
            final int y = sectionY << 4;
            if (shapes == null || !shapes.areEmpty(
                Math.max(minX, 0), Math.max(minY - y, 0), Math.max(minZ, 0), Math.min(maxX, 15), Math.min(maxY - y, 15), Math.min(maxZ, 15)
            )) {
                return false;
            }
        }

        return true;
    }
}
