package io.canvasmc.canvas.world.entities;

import java.util.Arrays;
import net.minecraft.world.phys.AABB;

/**
 * The bounding boxes of the entities in a chunk next to each other, so a search only reads the entities it hits, and
 * the columns of the chunk each of them touches, so it only reads the boxes near it
 */
public final class EntityBoxes {

    private static final int SIDES = 6;
    private static final int FEWEST = 4;
    private static final int LAST_BLOCK = 15;
    private static final int COLUMN_SHIFT = 1;
    private static final long FIRST_OF_EACH_ROW = 0x0101010101010101L;

    private final CrowdedCells cells;
    private final int minX;
    private final int minZ;
    private double[] sides = new double[FEWEST * SIDES];
    private long[] columns = new long[FEWEST];
    private int[] unused = new int[FEWEST]; // places given back, the last one is taken first
    private int unusedCount;
    private int places;

    /**
     * Creates the boxes of a chunk
     *
     * @param cells
     *     where the entities of the chunk's world are counted
     * @param chunkX
     *     where the chunk is
     * @param chunkZ
     *     where the chunk is
     */
    public EntityBoxes(final CrowdedCells cells, final int chunkX, final int chunkZ) {
        this.cells = cells;
        this.minX = chunkX << 4;
        this.minZ = chunkZ << 4;
    }

    public CrowdedCells cells() {
        return this.cells;
    }

    /**
     * Takes a place for the box of an entity
     *
     * @param box
     *     the box
     *
     * @return the place
     */
    public int add(final AABB box) {
        final int place = this.unusedCount == 0 ? this.places++ : this.unused[--this.unusedCount];
        if (place == this.columns.length) {
            this.sides = Arrays.copyOf(this.sides, this.sides.length << 1);
            this.columns = Arrays.copyOf(this.columns, this.columns.length << 1);
        }
        this.set(place, box);
        return place;
    }

    /**
     * Gives a place back
     *
     * @param place
     *     the place, which nobody may ask about anymore
     */
    public void remove(final int place) {
        if (this.unusedCount == this.unused.length) {
            this.unused = Arrays.copyOf(this.unused, this.unused.length << 1);
        }
        this.unused[this.unusedCount++] = place;
    }

    /**
     * Moves a box
     *
     * @param place
     *     the place of the box
     * @param box
     *     what it is now
     */
    public void set(final int place, final AABB box) {
        final double[] sides = this.sides;
        final int first = place * SIDES;
        sides[first] = box.minX;
        sides[first + 1] = box.minY;
        sides[first + 2] = box.minZ;
        sides[first + 3] = box.maxX;
        sides[first + 4] = box.maxY;
        sides[first + 5] = box.maxZ;
        this.columns[place] = this.columnsOf(box);
    }

    /**
     * Gets the columns of the chunk a box touches, where what is outside the chunk counts as its outermost ones: two
     * boxes that share none never intersect
     *
     * @param box
     *     the box
     *
     * @return a bit for each column, two blocks wide
     */
    public long columnsOf(final AABB box) {
        final int minX = column(box.minX - this.minX);
        final int minZ = column(box.minZ - this.minZ);
        final int maxX = column(box.maxX - this.minX);
        final int maxZ = column(box.maxZ - this.minZ);
        if (maxX < minX || maxZ < minZ) {
            return 0L;
        }

        final long row = (2L << maxX) - (1L << minX);
        return row * (FIRST_OF_EACH_ROW << (minZ << 3) & FIRST_OF_EACH_ROW >>> (7 - maxZ << 3));
    }

    private static int column(final double block) {
        return Math.clamp((int) block, 0, LAST_BLOCK) >> COLUMN_SHIFT;
    }

    /**
     * Gets if a box intersects another one
     *
     * @param place
     *     the place of the box
     * @param box
     *     the other box
     * @param columns
     *     what {@link #columnsOf(AABB)} gives for the other box
     *
     * @return {@code true} if it does, {@code false} otherwise
     */
    public boolean intersects(final int place, final AABB box, final long columns) {
        return (this.columns[place] & columns) != 0L && this.intersects(place, box);
    }

    /**
     * Gets if a box intersects another one, the same as {@link AABB#intersects(AABB)} does
     *
     * @param place
     *     the place of the box
     * @param box
     *     the other box
     *
     * @return {@code true} if it does, {@code false} otherwise
     */
    public boolean intersects(final int place, final AABB box) {
        final double[] sides = this.sides;
        final int first = place * SIDES;
        return sides[first] < box.maxX && sides[first + 3] > box.minX
            && sides[first + 2] < box.maxZ && sides[first + 5] > box.minZ
            && sides[first + 1] < box.maxY && sides[first + 4] > box.minY;
    }
}
