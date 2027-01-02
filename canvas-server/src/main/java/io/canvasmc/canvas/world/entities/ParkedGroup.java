package io.canvasmc.canvas.world.entities;

import java.util.Arrays;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.world.entity.Entity;

/**
 * Parked entities of one chunk that are shown from equally far away. Where they are is kept here, so that measuring how far a
 * player is from each of them doesn't look at any.
 */
public final class ParkedGroup {
    private static final int INITIAL_SIZE = 4;

    final ParkedEntities.ParkedChunk chunk;
    final int range;
    final double rangeY;
    final boolean reached; // only shown to who is about to reach them
    ChunkMap.TrackedEntity[] tracked = new ChunkMap.TrackedEntity[INITIAL_SIZE];
    double[] x = new double[INITIAL_SIZE];
    double[] y = new double[INITIAL_SIZE];
    double[] z = new double[INITIAL_SIZE];
    double[] width = new double[INITIAL_SIZE];
    int size;
    int firstNew; // it isn't known yet who sees those from here on
    private double minX = Double.POSITIVE_INFINITY;
    private double maxX = Double.NEGATIVE_INFINITY;
    private double minY = Double.POSITIVE_INFINITY;
    private double maxY = Double.NEGATIVE_INFINITY;
    private double minZ = Double.POSITIVE_INFINITY;
    private double maxZ = Double.NEGATIVE_INFINITY;
    private double minWidth = Double.POSITIVE_INFINITY;
    private double maxWidth = Double.NEGATIVE_INFINITY;

    ParkedGroup(final ParkedEntities.ParkedChunk chunk, final int range, final double rangeY, final boolean reached) {
        this.chunk = chunk;
        this.range = range;
        this.rangeY = rangeY;
        this.reached = reached;
    }

    void add(final ChunkMap.TrackedEntity added) {
        if (this.size == this.tracked.length) {
            final int capacity = this.size << 1;
            this.tracked = Arrays.copyOf(this.tracked, capacity);
            this.x = Arrays.copyOf(this.x, capacity);
            this.y = Arrays.copyOf(this.y, capacity);
            this.z = Arrays.copyOf(this.z, capacity);
            this.width = Arrays.copyOf(this.width, capacity);
        }

        final Entity entity = added.canvas$entity();
        final int index = this.size++;
        this.tracked[index] = added;
        this.x[index] = entity.getX();
        this.y[index] = entity.getY();
        this.z[index] = entity.getZ();
        this.width[index] = entity.getBbWidth();
        added.canvas$place(this, index);

        this.minX = Math.min(this.minX, this.x[index]);
        this.maxX = Math.max(this.maxX, this.x[index]);
        this.minY = Math.min(this.minY, this.y[index]);
        this.maxY = Math.max(this.maxY, this.y[index]);
        this.minZ = Math.min(this.minZ, this.z[index]);
        this.maxZ = Math.max(this.maxZ, this.z[index]);
        this.minWidth = Math.min(this.minWidth, this.width[index]);
        this.maxWidth = Math.max(this.maxWidth, this.width[index]);
    }

    // the new ones stay behind the others
    void remove(final ChunkMap.TrackedEntity removed, final int index) {
        int hole = index;
        if (hole < this.firstNew) {
            this.move(--this.firstNew, hole);
            hole = this.firstNew;
        }
        this.move(--this.size, hole);
        this.tracked[this.size] = null;
        removed.canvas$place(null, 0);
    }

    private void move(final int from, final int to) {
        if (from == to) {
            return;
        }

        this.tracked[to] = this.tracked[from];
        this.x[to] = this.x[from];
        this.y[to] = this.y[from];
        this.z[to] = this.z[from];
        this.width[to] = this.width[from];
        this.tracked[to].canvas$place(this, to);
    }

    // how close a player has to be to be shown one of this width
    double range(final double viewRange, final double reach, final double width) {
        final double range = Math.min(this.range, viewRange);
        return this.reached ? Math.min(range, reach + width + ChunkMap.TrackedEntity.INTERACTION_TRACKING_MARGIN) : range;
    }

    /**
     * Gets if the range of one of them may end within a distance of a player
     *
     * @return {@code false} if the player is farther inside or outside the range of each
     */
    boolean mayEndNear(final double x, final double y, final double z, final double viewRange, final double reach, final double distance) {
        final double nearX = Math.max(0.0, Math.max(this.minX - x, x - this.maxX));
        final double nearZ = Math.max(0.0, Math.max(this.minZ - z, z - this.maxZ));
        final double outer = this.range(viewRange, reach, this.maxWidth) + distance;
        if (outer < 0.0 || nearX * nearX + nearZ * nearZ > outer * outer) {
            return false;
        }

        final double nearY = Math.max(0.0, Math.max(this.minY - y, y - this.maxY));
        if (nearY > this.rangeY + distance) {
            return false;
        }

        final double farX = Math.max(Math.abs(x - this.minX), Math.abs(x - this.maxX));
        final double farY = Math.max(Math.abs(y - this.minY), Math.abs(y - this.maxY));
        final double farZ = Math.max(Math.abs(z - this.minZ), Math.abs(z - this.maxZ));
        final double inner = this.range(viewRange, reach, this.minWidth) - distance;
        return inner < 0.0 || farX * farX + farZ * farZ > inner * inner || farY > this.rangeY - distance;
    }
}
