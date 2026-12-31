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
    private int changes;

    private SectionShapes(final PalettedContainer<BlockState> blocks) {
        final PalettedContainer.Data<BlockState> data = blocks.data;
        final BitStorage storage = data.storage();
        final Palette<BlockState> palette = data.palette();
        this.changes = blocks.canvas$changes;

        for (int row = 0; row < 16 * 16; ++row) {
            long shapes = 0L;
            for (int x = 0; x < 16; ++x) {
                shapes |= (long) palette.valueFor(storage.get(row << 4 | x)).canvas$shape() << (x << 1);
            }
            this.rows[row >> 1] |= shapes << ((row & 1) << 5);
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
        ++this.changes;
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
