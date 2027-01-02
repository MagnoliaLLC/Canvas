package io.canvasmc.canvas.world.chunk;

import net.minecraft.util.BitStorage;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.Palette;
import net.minecraft.world.level.chunk.PalettedContainer;
import org.jspecify.annotations.Nullable;

/**
 * What the blocks of a section are to someone moving into them, in two bits each, so only the ones in the way that aren't
 * told by these are read.
 */
public final class SectionShapes {
    /** Nobody collides with it */
    public static final int EMPTY = 0;
    /** Only the block itself tells */
    public static final int OTHER = 1;
    /** Only those who stand on fluids collide with it */
    public static final int FLUID = 2;
    /** Everybody collides with all of it, and nothing of it is outside its block */
    public static final int CUBE = 3;

    // a section is told from its blocks once it was moved in this often
    private static final int WORTH_READING = 32;
    private static final int EVERY_BLOCK = 0x55555555;

    // two rows of blocks along the X axis each, a layer of blocks after the other
    private final long[] rows = new long[16 << 3];
    // four rows of blocks along the X axis each, with a bit for each block that is open
    private final long[] open = new long[16 << 2];
    // the same with a bit for each that is air
    private final long[] air = new long[16 << 2];
    private int changes;

    private SectionShapes(final PalettedContainer<BlockState> blocks) {
        final PalettedContainer.Data<BlockState> data = blocks.data;
        final BitStorage storage = data.storage();
        final Palette<BlockState> palette = data.palette();
        this.changes = blocks.canvas$changes;

        for (int row = 0; row < 16 * 16; ++row) {
            long shapes = 0L;
            long open = 0L;
            long air = 0L;
            for (int x = 0; x < 16; ++x) {
                final BlockState state = palette.valueFor(storage.get(row << 4 | x));
                shapes |= (long) state.canvas$shape() << (x << 1);
                open |= (isOpen(state) ? 1L : 0L) << x;
                air |= (state.isAir() ? 1L : 0L) << x;
            }
            this.rows[row >> 1] |= shapes << ((row & 1) << 5);
            this.open[row >> 2] |= open << ((row & 3) << 4);
            this.air[row >> 2] |= air << ((row & 3) << 4);
        }
    }

    /**
     * Gets the shapes of a section, now that something moves in it
     *
     * @param shapes
     *     the ones it was told from its blocks before, if any
     * @param blocks
     *     its blocks
     * @param moves
     *     how often it was moved in without them
     *
     * @return the shapes, or {@code null} if it isn't worth to tell them yet
     */
    public static @Nullable SectionShapes onMove(final @Nullable SectionShapes shapes, final PalettedContainer<BlockState> blocks, final int moves) {
        if (shapes != null && shapes.changes == blocks.canvas$changes) {
            return shapes;
        }

        return moves < WORTH_READING ? null : new SectionShapes(blocks);
    }

    /**
     * Follows a change of a block, the last one of its section
     *
     * @param x
     *     the X coordinate of the block in the section
     * @param y
     *     the Y coordinate of the block in the section
     * @param z
     *     the Z coordinate of the block in the section
     * @param state
     *     what it is now
     */
    public void set(final int x, final int y, final int z, final BlockState state) {
        final int row = y << 3 | z >> 1;
        final int shift = (z & 1) << 5 | x << 1;
        this.rows[row] = this.rows[row] & ~(3L << shift) | (long) state.canvas$shape() << shift;
        final int place = (z & 3) << 4 | x;
        this.open[y << 2 | z >> 2] = this.open[y << 2 | z >> 2] & ~(1L << place) | (isOpen(state) ? 1L : 0L) << place;
        this.air[y << 2 | z >> 2] = this.air[y << 2 | z >> 2] & ~(1L << place) | (state.isAir() ? 1L : 0L) << place;
        ++this.changes;
    }

    // nobody collides with it, it isn't in a fluid and does nothing to those in it
    private static boolean isOpen(final BlockState state) {
        return state.canvas$shape() == EMPTY && state.canvas$noInsideEffect;
    }

    /**
     * Gets if some blocks neither hold anything to collide with, nor any fluid, nor anything that acts on those in them
     *
     * @param minX
     *     the lowest X coordinate of the blocks in the section
     * @param minY
     *     the lowest Y coordinate of the blocks in the section
     * @param minZ
     *     the lowest Z coordinate of the blocks in the section
     * @param maxX
     *     the highest X coordinate of the blocks in the section
     * @param maxY
     *     the highest Y coordinate of the blocks in the section
     * @param maxZ
     *     the highest Z coordinate of the blocks in the section
     *
     * @return {@code true} if all of them are that open, {@code false} otherwise
     */
    public boolean areOpen(final int minX, final int minY, final int minZ, final int maxX, final int maxY, final int maxZ) {
        return areAll(this.open, minX, minY, minZ, maxX, maxY, maxZ);
    }

    /**
     * Gets if some blocks are nothing but air, which makes them open as well
     *
     * @param minX
     *     the lowest X coordinate of the blocks in the section
     * @param minY
     *     the lowest Y coordinate of the blocks in the section
     * @param minZ
     *     the lowest Z coordinate of the blocks in the section
     * @param maxX
     *     the highest X coordinate of the blocks in the section
     * @param maxY
     *     the highest Y coordinate of the blocks in the section
     * @param maxZ
     *     the highest Z coordinate of the blocks in the section
     *
     * @return {@code true} if all of them are air, {@code false} otherwise
     */
    public boolean areAir(final int minX, final int minY, final int minZ, final int maxX, final int maxY, final int maxZ) {
        return areAll(this.air, minX, minY, minZ, maxX, maxY, maxZ);
    }

    private static boolean areAll(final long[] bits, final int minX, final int minY, final int minZ, final int maxX, final int maxY, final int maxZ) {
        final long wanted = (1L << maxX + 1) - (1L << minX);
        for (int y = minY; y <= maxY; ++y) {
            for (int z = minZ; z <= maxZ; ++z) {
                if ((bits[y << 2 | z >> 2] >>> ((z & 3) << 4) & wanted) != wanted) {
                    return false;
                }
            }
        }

        return true;
    }

    /**
     * Gets if one of some blocks may be collided with by those who don't stand on fluids
     *
     * @param minX
     *     the lowest X coordinate of the blocks in the section
     * @param minY
     *     the lowest Y coordinate of the blocks in the section
     * @param minZ
     *     the lowest Z coordinate of the blocks in the section
     * @param maxX
     *     the highest X coordinate of the blocks in the section
     * @param maxY
     *     the highest Y coordinate of the blocks in the section
     * @param maxZ
     *     the highest Z coordinate of the blocks in the section
     *
     * @return {@code true} if there is one, {@code false} otherwise
     */
    public boolean haveSolid(final int minX, final int minY, final int minZ, final int maxX, final int maxY, final int maxZ) {
        for (int y = minY; y <= maxY; ++y) {
            for (int z = minZ; z <= maxZ; ++z) {
                if ((this.row(y, z, minX, maxX) & EVERY_BLOCK) != 0) {
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * Gets if what one of some blocks is to someone moving is only told by the block, as with all that reach out of theirs
     *
     * @param minX
     *     the lowest X coordinate of the blocks in the section
     * @param minY
     *     the lowest Y coordinate of the blocks in the section
     * @param minZ
     *     the lowest Z coordinate of the blocks in the section
     * @param maxX
     *     the highest X coordinate of the blocks in the section
     * @param maxY
     *     the highest Y coordinate of the blocks in the section
     * @param maxZ
     *     the highest Z coordinate of the blocks in the section
     *
     * @return {@code true} if there is one, {@code false} otherwise
     */
    public boolean haveOther(final int minX, final int minY, final int minZ, final int maxX, final int maxY, final int maxZ) {
        for (int y = minY; y <= maxY; ++y) {
            for (int z = minZ; z <= maxZ; ++z) {
                final int row = this.row(y, z, minX, maxX);
                if ((row & ~(row >>> 1) & EVERY_BLOCK) != 0) {
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * Gets if nobody collides with any of some blocks
     *
     * @param minX
     *     the lowest X coordinate of the blocks in the section
     * @param minY
     *     the lowest Y coordinate of the blocks in the section
     * @param minZ
     *     the lowest Z coordinate of the blocks in the section
     * @param maxX
     *     the highest X coordinate of the blocks in the section
     * @param maxY
     *     the highest Y coordinate of the blocks in the section
     * @param maxZ
     *     the highest Z coordinate of the blocks in the section
     *
     * @return {@code true} if nobody does, {@code false} otherwise
     */
    public boolean areEmpty(final int minX, final int minY, final int minZ, final int maxX, final int maxY, final int maxZ) {
        final long wanted = (wanted(minX, maxX) & 0xFFFFFFFFL) * 0x100000001L;
        for (int y = minY; y <= maxY; ++y) {
            for (int pair = minZ >> 1; pair <= maxZ >> 1; ++pair) {
                long rows = this.rows[y << 3 | pair] & wanted;
                rows &= (pair << 1) < minZ ? -1L << 32 : -1L;
                rows &= (pair << 1 | 1) > maxZ ? 0xFFFFFFFFL : -1L;
                if (rows != 0L) {
                    return false;
                }
            }
        }

        return true;
    }

    /**
     * Gets the shapes of a section where they are known, without telling them
     *
     * @param shapes
     *     the ones it was told from its blocks before, if any
     * @param blocks
     *     its blocks
     *
     * @return the shapes, or {@code null} if they aren't known
     */
    public static @Nullable SectionShapes ifTold(final @Nullable SectionShapes shapes, final PalettedContainer<BlockState> blocks) {
        return shapes != null && shapes.changes == blocks.canvas$changes ? shapes : null;
    }

    /**
     * Gets the shape of a block
     *
     * @param x
     *     the X coordinate of the block in the section
     * @param y
     *     the Y coordinate of the block in the section
     * @param z
     *     the Z coordinate of the block in the section
     *
     * @return its shape
     */
    public int at(final int x, final int y, final int z) {
        return (int) (this.rows[y << 3 | z >> 1] >>> ((z & 1) << 5 | x << 1)) & 3;
    }

    /**
     * Gets a row of blocks of a section whose shapes aren't told
     *
     * @param minX
     *     the lowest X coordinate wanted
     * @param maxX
     *     the highest X coordinate wanted
     *
     * @return the same as {@link #row}, with every wanted block to be read
     */
    public static int unknownRow(final int minX, final int maxX) {
        return EVERY_BLOCK & wanted(minX, maxX);
    }

    private static int wanted(final int minX, final int maxX) {
        return -1 << (minX << 1) & -1 >>> 30 - (maxX << 1);
    }

    /**
     * Gets a row of blocks
     *
     * @param y
     *     the Y coordinate of the row in the section
     * @param z
     *     the Z coordinate of the row in the section
     * @param minX
     *     the lowest X coordinate wanted
     * @param maxX
     *     the highest X coordinate wanted
     *
     * @return the shape of each of its blocks, those that aren't wanted being empty
     */
    public int row(final int y, final int z, final int minX, final int maxX) {
        return (int) (this.rows[y << 3 | z >> 1] >>> ((z & 1) << 5)) & wanted(minX, maxX);
    }
}
