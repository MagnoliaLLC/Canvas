package io.canvasmc.canvas.world.chunk;

/**
 * Arrays a thread that generates chunks needs over and over, each for one step at a time.
 *
 * @implNote What is in them is left from the last time, and they may be longer than what is asked for.
 */
public final class GenerationBuffers {
    private static final ThreadLocal<GenerationBuffers> LOCAL = ThreadLocal.withInitial(GenerationBuffers::new);

    private double[] oreParts = new double[0];
    private int[] columnMinY = new int[0];
    private int[] columnMaxY = new int[0];
    private double[] biomeFiddle = new double[0];
    private final double[] biomeCorners = new double[3 * 4 * 8];
    private final BlockRows blockRows = new BlockRows();
    private final int[] heights = new int[4 * 16 * 16];
    private final long[] openColumns = new long[16];

    private GenerationBuffers() {}

    /**
     * Gets the buffers of the current thread
     *
     * @return the buffers
     */
    public static GenerationBuffers local() {
        return LOCAL.get();
    }

    /**
     * Gets the array for where the parts of an ore vein are
     *
     * @param length
     *     the least length
     *
     * @return the array
     */
    public double[] oreParts(final int length) {
        if (this.oreParts.length < length) {
            this.oreParts = new double[length];
        }
        return this.oreParts;
    }

    /**
     * Gets the array for where the columns of an ore vein start
     *
     * @param length
     *     the least length
     *
     * @return the array
     */
    public int[] columnMinY(final int length) {
        if (this.columnMinY.length < length) {
            this.columnMinY = new int[length];
        }
        return this.columnMinY;
    }

    /**
     * Gets the array for where the columns of an ore vein end
     *
     * @param length
     *     the least length
     *
     * @return the array
     */
    public int[] columnMaxY(final int length) {
        if (this.columnMaxY.length < length) {
            this.columnMaxY = new int[length];
        }
        return this.columnMaxY;
    }

    /**
     * Gets the array for how far the borders of biomes are moved
     *
     * @param length
     *     the least length
     *
     * @return the array
     */
    public double[] biomeFiddle(final int length) {
        if (this.biomeFiddle.length < length) {
            this.biomeFiddle = new double[length];
        }
        return this.biomeFiddle;
    }

    /**
     * Gets the array for how far the places of a cell are from the corners around it
     *
     * @return the array, with a value for each axis, place on it and corner
     */
    public double[] biomeCorners() {
        return this.biomeCorners;
    }

    /**
     * Gets what reads the blocks of a section in rows
     *
     * @return the reader
     */
    public BlockRows blockRows() {
        return this.blockRows;
    }

    /**
     * Gets the array for the heights of up to four heightmaps
     *
     * @return the array
     */
    public int[] heights() {
        return this.heights;
    }

    /**
     * Gets the array for which columns of a chunk have no height yet
     *
     * @return the array, with a value for each row of columns
     */
    public long[] openColumns() {
        return this.openColumns;
    }
}
