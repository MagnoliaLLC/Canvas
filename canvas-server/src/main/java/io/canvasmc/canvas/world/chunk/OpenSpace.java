package io.canvasmc.canvas.world.chunk;

import ca.spottedleaf.moonrise.patches.block_counting.BlockCountingChunkSection;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.jspecify.annotations.Nullable;

/**
 * Tells whether whoever is in some blocks can be affected by any block at all, from what their sections keep of them.
 */
public final class OpenSpace {
    /** Something is in the way there and something acts on who is there, or it isn't known */
    public static final int NONE = 0;
    /** They hold no fluid, nothing that acts on who is in them and nothing to collide with, though what is next to them may reach in */
    public static final int UNAFFECTED = 1;
    /** Nothing in them or next to them is collided with there, except by those who stand on fluids */
    public static final int UNHINDERED = 2;
    /** They are nothing but air */
    public static final int EMPTY = 4;

    private OpenSpace() {
    }

    /**
     * Looks at some blocks
     *
     * @param level
     *     where they are
     * @param minX
     *     the lowest X coordinate of the blocks
     * @param minY
     *     the lowest Y coordinate of the blocks
     * @param minZ
     *     the lowest Z coordinate of the blocks
     * @param maxX
     *     the highest X coordinate of the blocks
     * @param maxY
     *     the highest Y coordinate of the blocks
     * @param maxZ
     *     the highest Z coordinate of the blocks
     *
     * @return {@link #UNAFFECTED}, {@link #UNHINDERED} and {@link #EMPTY} as far as they apply, otherwise {@link #NONE}
     */
    public static int look(final Level level, final int minX, final int minY, final int minZ, final int maxX, final int maxY, final int maxZ) {
        int found = UNAFFECTED | UNHINDERED | EMPTY;
        // the blocks next to them may be in more sections than they are
        for (int chunkZ = minZ - 1 >> 4; chunkZ <= maxZ + 1 >> 4; ++chunkZ) {
            for (int chunkX = minX - 1 >> 4; chunkX <= maxX + 1 >> 4; ++chunkX) {
                final @Nullable ChunkAccess chunk = level.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false);
                if (chunk == null) {
                    return NONE;
                }

                final LevelChunkSection[] sections = chunk.getSections();
                final int bottom = chunk.getMinSectionY();
                for (int sectionY = Math.max(minY - 1 >> 4, bottom); sectionY <= maxY + 1 >> 4 && sectionY - bottom < sections.length; ++sectionY) {
                    final LevelChunkSection section = sections[sectionY - bottom];
                    final int x = chunkX << 4;
                    final int y = sectionY << 4;
                    final int z = chunkZ << 4;
                    final boolean onlyNextToThem = x > maxX || x + 15 < minX || y > maxY || y + 15 < minY || z > maxZ || z + 15 < minZ;
                    final boolean mayReachOut = ((BlockCountingChunkSection) section).moonrise$hasSpecialCollidingBlocks();
                    if (section.hasOnlyAir() || onlyNextToThem && !mayReachOut) {
                        continue;
                    }

                    final @Nullable SectionShapes shapes = section.canvas$shapesForMove();
                    if (shapes == null) {
                        return NONE;
                    }

                    final int lowX = Math.max(minX - x, 0);
                    final int lowY = Math.max(minY - y, 0);
                    final int lowZ = Math.max(minZ - z, 0);
                    final int highX = Math.min(maxX - x, 15);
                    final int highY = Math.min(maxY - y, 15);
                    final int highZ = Math.min(maxZ - z, 15);
                    if (!onlyNextToThem && !shapes.areAir(lowX, lowY, lowZ, highX, highY, highZ)) {
                        found &= ~EMPTY;
                        if (!shapes.areOpen(lowX, lowY, lowZ, highX, highY, highZ)) {
                            found &= ~UNAFFECTED;
                            if (shapes.haveSolid(lowX, lowY, lowZ, highX, highY, highZ)) {
                                return NONE;
                            }
                        }
                    }
                    if (mayReachOut && shapes.haveOther(
                        Math.max(minX - 1 - x, 0), Math.max(minY - 1 - y, 0), Math.max(minZ - 1 - z, 0),
                        Math.min(maxX + 1 - x, 15), Math.min(maxY + 1 - y, 15), Math.min(maxZ + 1 - z, 15)
                    )) {
                        found &= ~UNHINDERED;
                    }
                    if (found == NONE) {
                        return NONE;
                    }
                }
            }
        }

        return found;
    }
}
