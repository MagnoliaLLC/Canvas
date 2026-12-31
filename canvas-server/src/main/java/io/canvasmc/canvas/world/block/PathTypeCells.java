package io.canvasmc.canvas.world.block;

import it.unimi.dsi.fastutil.HashCommon;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.pathfinder.PathType;
import org.jspecify.annotations.Nullable;

/**
 * Path types by position, in cells of 4x4x4 blocks that take one cache line each, since a search goes
 * from block to block. A cell gives way to another one that wants its place, and there are more
 * places once that happens a lot, and fewer again once it does not.
 */
public final class PathTypeCells {

    private static final int FEWEST = 16;
    private static final int MOST = 32768;
    private static final int BLOCKS_SHIFT = 6;
    private static final long NO_CELL = Long.MAX_VALUE; // too far out to be one

    private static final PathType[] TYPES = PathType.values();

    private long[] cells = noCells(FEWEST);
    private byte[] types = new byte[FEWEST << BLOCKS_SHIFT]; // one more than the ordinal, 0 is not known
    private int placed;
    private int replaced;

    private static long[] noCells(final int count) {
        final long[] cells = new long[count];
        Arrays.fill(cells, NO_CELL);
        return cells;
    }

    private static long cellOf(final int x, final int y, final int z) {
        return BlockPos.asLong(x >> 2, y >> 2, z >> 2);
    }

    private static int blockOf(final int place, final int x, final int y, final int z) {
        return place << BLOCKS_SHIFT | (y & 3) << 4 | (z & 3) << 2 | x & 3;
    }

    private int placeOf(final long cell) {
        return (int) HashCommon.mix(cell) & this.cells.length - 1;
    }

    public @Nullable PathType get(final int x, final int y, final int z) {
        final long cell = cellOf(x, y, z);
        final int place = this.placeOf(cell);
        if (this.cells[place] != cell) {
            return null;
        }

        final int type = this.types[blockOf(place, x, y, z)];
        return type == 0 ? null : TYPES[type - 1];
    }

    public void put(final int x, final int y, final int z, final PathType type) {
        final long cell = cellOf(x, y, z);
        int place = this.placeOf(cell);
        if (this.cells[place] != cell) {
            ++this.placed;
            if (this.cells[place] != NO_CELL && ++this.replaced > this.cells.length && this.cells.length < MOST) {
                this.resize(this.cells.length << 1);
                place = this.placeOf(cell);
            } else {
                Arrays.fill(this.types, place << BLOCKS_SHIFT, place + 1 << BLOCKS_SHIFT, (byte) 0);
            }
            this.cells[place] = cell;
        }
        this.types[blockOf(place, x, y, z)] = (byte) (type.ordinal() + 1);
    }

    private void resize(final int places) {
        this.cells = noCells(places);
        this.types = new byte[places << BLOCKS_SHIFT];
        this.placed = 0;
        this.replaced = 0;
    }

    // has half the places when less than a quarter of them were taken since the last time
    public void trim() {
        if (this.cells.length > FEWEST && this.placed < this.cells.length >> 2) {
            this.resize(this.cells.length >> 1);
        }
        this.placed = 0;
        this.replaced = 0;
    }

    int places() {
        return this.cells.length;
    }

    public void forget(final int x, final int y, final int z) {
        final long cell = cellOf(x, y, z);
        final int place = this.placeOf(cell);
        if (this.cells[place] == cell) {
            this.types[blockOf(place, x, y, z)] = 0;
        }
    }

    public void clear() {
        Arrays.fill(this.cells, NO_CELL);
    }
}
