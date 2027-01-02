package io.canvasmc.canvas.world.chunk;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

/**
 * The blocks around one mob that are known to hide nobody, while it looks at many others one after the other. Blocks told
 * once are not asked again for the next, so it is only used as long as neither the mob nor any block can change in between.
 */
public final class ClearView {
    // one box for each of the four ways to look, so that a wall on one side doesn't hide the others
    private static final int MIN_X = 0;
    private static final int MIN_Y = 1;
    private static final int MIN_Z = 2;
    private static final int MAX_X = 3;
    private static final int MAX_Y = 4;
    private static final int MAX_Z = 5;
    private static final int BLOCKED = 6;
    private static final int BOX = 7;
    // where that many looks went through something, the next one that goes farther likely does as well
    private static final int MOST_BLOCKED = 4;

    private final int[] boxes = new int[4 * BOX];

    public ClearView() {
        for (int box = 0; box < this.boxes.length; box += BOX) {
            java.util.Arrays.fill(this.boxes, box + MIN_X, box + MIN_Z + 1, Integer.MAX_VALUE);
            java.util.Arrays.fill(this.boxes, box + MAX_X, box + MAX_Z + 1, Integer.MIN_VALUE);
        }
    }

    /**
     * Gets if nothing is between the eyes of two entities
     *
     * @param looking
     *     the mob this is the view of
     * @param target
     *     the one it looks at
     *
     * @return {@code true} if that is sure, {@code false} if it has to be looked at on its own
     */
    public boolean reaches(final Entity looking, final Entity target) {
        final Level level = looking.level();
        if (target.level() != level) {
            return false;
        }

        final double fromX = looking.getX();
        final double fromY = looking.getEyeY();
        final double fromZ = looking.getZ();
        final double toX = target.getX();
        final double toY = target.getEyeY();
        final double toZ = target.getZ();
        final int minX = Mth.floor(Math.min(fromX, toX) - SightLine.MARGIN);
        final int minY = Mth.floor(Math.min(fromY, toY) - SightLine.MARGIN);
        final int minZ = Mth.floor(Math.min(fromZ, toZ) - SightLine.MARGIN);
        final int maxX = Mth.floor(Math.max(fromX, toX) + SightLine.MARGIN);
        final int maxY = Mth.floor(Math.max(fromY, toY) + SightLine.MARGIN);
        final int maxZ = Mth.floor(Math.max(fromZ, toZ) + SightLine.MARGIN);
        final int[] boxes = this.boxes;
        final int box = ((toX < fromX ? 1 : 0) | (toZ < fromZ ? 2 : 0)) * BOX;
        if (minX >= boxes[box + MIN_X] && minY >= boxes[box + MIN_Y] && minZ >= boxes[box + MIN_Z]
            && maxX <= boxes[box + MAX_X] && maxY <= boxes[box + MAX_Y] && maxZ <= boxes[box + MAX_Z]) {
            return true;
        }
        if (boxes[box + BLOCKED] == MOST_BLOCKED || SightLine.isTooFar(minX, minY, minZ, maxX, maxY, maxZ)) {
            return false;
        }

        // all looks this way start at the same eyes, so both boxes together are only a little more than the farther one
        final int allMinX = Math.min(minX, boxes[box + MIN_X]);
        final int allMinY = Math.min(minY, boxes[box + MIN_Y]);
        final int allMinZ = Math.min(minZ, boxes[box + MIN_Z]);
        final int allMaxX = Math.max(maxX, boxes[box + MAX_X]);
        final int allMaxY = Math.max(maxY, boxes[box + MAX_Y]);
        final int allMaxZ = Math.max(maxZ, boxes[box + MAX_Z]);
        if (!SightLine.isEmpty(level, allMinX, allMinY, allMinZ, allMaxX, allMaxY, allMaxZ)) {
            ++boxes[box + BLOCKED];
            return false;
        }

        boxes[box + MIN_X] = allMinX;
        boxes[box + MIN_Y] = allMinY;
        boxes[box + MIN_Z] = allMinZ;
        boxes[box + MAX_X] = allMaxX;
        boxes[box + MAX_Y] = allMaxY;
        boxes[box + MAX_Z] = allMaxZ;
        return true;
    }
}
