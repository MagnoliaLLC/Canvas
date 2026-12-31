package io.canvasmc.canvas.world.entities;

import java.util.Arrays;
import net.minecraft.world.phys.AABB;

/**
 * The bounding boxes of the entities in a chunk next to each other, so a search only reads the entities it hits
 */
public final class EntityBoxes {

    private static final int SIDES = 6;
    private static final int FEWEST = 4;

    private double[] sides = new double[FEWEST * SIDES];
    private int[] unused = new int[FEWEST]; // places given back, the last one is taken first
    private int unusedCount;
    private int places;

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
        if (place * SIDES == this.sides.length) {
            this.sides = Arrays.copyOf(this.sides, this.sides.length << 1);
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
