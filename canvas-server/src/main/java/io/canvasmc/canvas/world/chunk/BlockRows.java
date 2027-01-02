package io.canvasmc.canvas.world.chunk;

import java.util.Arrays;
import java.util.function.ToLongFunction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;

/**
 * Reads the blocks of a section in rows of 16 along x, as bits that say which of them have a property.
 *
 * @implNote Each value of the palette is asked once. Up to four properties are read at once, each has 16 bits of a row.
 */
public final class BlockRows {
    private static final int MOST_VALUES = 256;

    private final long[] properties = new long[MOST_VALUES];
    private long[] raw = new long[0];
    private int bits;
    private int perLong;
    private long lastWord;
    private long lastRow;

    /**
     * Starts to read a section
     *
     * @param states
     *     the blocks
     * @param property
     *     gives the first of the 16 bits of each property that a block has
     *
     * @return whether it has few enough different blocks, nothing may be read from it otherwise
     */
    public boolean read(final PalettedContainer<BlockState> states, final ToLongFunction<BlockState> property) {
        final PalettedContainer.Data<BlockState> data = states.data;
        final int size = data.palette().getSize();
        final int values = data.canvas$mask() + 1;
        if (values > MOST_VALUES || size > values) {
            return false;
        }

        for (int id = 0; id < size; id++) {
            this.properties[id] = property.applyAsLong(data.palette().valueFor(id));
        }
        // another thread may add more, which have none
        Arrays.fill(this.properties, size, values, 0L);

        this.raw = data.canvas$raw();
        this.bits = values == 1 ? 0 : data.storage().getBits();
        this.perLong = values == 1 ? 0 : Long.SIZE / this.bits;
        this.lastWord = 0L;
        this.lastRow = this.properties[0] * 0xFFFFL;
        return true;
    }

    /**
     * Reads a row
     *
     * @param row
     *     which one, by y and then z
     *
     * @return the bits
     */
    public long row(final int row) {
        if (this.bits == 0) {
            return this.lastRow;
        }
        if (this.bits != 4) {
            return this.spreadRow(row << 4);
        }

        long word = this.raw[row];
        if (word == this.lastWord) {
            return this.lastRow;
        }

        this.lastWord = word;
        long read = 0L;
        for (int x = 0; x < 16; x++) {
            read |= this.properties[(int) word & 15] << x;
            word >>>= 4;
        }
        this.lastRow = read;
        return read;
    }

    /**
     * Reads a row along z instead
     *
     * @param y
     *     its layer
     * @param x
     *     where it is
     *
     * @return the bits, the first for the lowest z
     */
    public long rowAlongZ(final int y, final int x) {
        if (this.bits == 0) {
            return this.lastRow;
        }

        long read = 0L;
        for (int z = 0; z < 16; z++) {
            final int index = y << 8 | z << 4 | x;
            final int at = index / this.perLong;
            read |= this.properties[(int) (this.raw[at] >>> (index - at * this.perLong) * this.bits) & (1 << this.bits) - 1] << z;
        }
        return read;
    }

    private long spreadRow(final int index) {
        int at = index / this.perLong;
        int left = this.perLong - (index - at * this.perLong);
        long word = this.raw[at] >>> (this.perLong - left) * this.bits;
        long read = 0L;

        for (int x = 0; x < 16; x++) {
            if (left-- == 0) {
                word = this.raw[++at];
                left = this.perLong - 1;
            }
            read |= this.properties[(int) word & (1 << this.bits) - 1] << x;
            word >>>= this.bits;
        }
        return read;
    }
}
