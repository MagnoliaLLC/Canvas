package io.canvasmc.canvas.world.entities;

import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * The fluids in the blocks an entity touches. What is told of them only depends on these blocks and the ones next to them,
 * so it is read once for as long as the entity touches the same ones and none of them changed.
 */
public final class TouchedFluids {
    private static final int FEWEST = 2;

    private final int minX;
    private final int minY;
    private final int minZ;
    private final int maxX;
    private final int maxY;
    private final int maxZ;
    private int size;
    private BlockPos[] positions = new BlockPos[FEWEST];
    private FluidState[] states = new FluidState[FEWEST];
    private float[] heights = new float[FEWEST];
    private float[] cameraHeights = new float[FEWEST];
    private @Nullable Vec3[] flows = new Vec3[FEWEST];

    /**
     * Reads the fluids in some blocks
     *
     * @param level
     *     what to read them from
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
     */
    public TouchedFluids(final BlockGetter level, final int minX, final int minY, final int minZ, final int maxX, final int maxY, final int maxZ) {
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;

        final BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
        for (int x = minX; x <= maxX; ++x) {
            for (int y = minY; y <= maxY; ++y) {
                for (int z = minZ; z <= maxZ; ++z) {
                    final FluidState state = level.getFluidState(position.set(x, y, z));
                    if (!state.isEmpty()) {
                        this.add(position.immutable(), state, state.getHeight(level, position));
                    }
                }
            }
        }
    }

    private void add(final BlockPos position, final FluidState state, final float height) {
        if (this.size == this.states.length) {
            final int more = this.size << 1;
            this.positions = Arrays.copyOf(this.positions, more);
            this.states = Arrays.copyOf(this.states, more);
            this.heights = Arrays.copyOf(this.heights, more);
            this.cameraHeights = Arrays.copyOf(this.cameraHeights, more);
            this.flows = Arrays.copyOf(this.flows, more);
        }
        this.positions[this.size] = position;
        this.states[this.size] = state;
        this.heights[this.size++] = height;
    }

    /**
     * Gets if these are the fluids in some blocks, as long as none of them changed
     *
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
     * @return {@code true} if they are, {@code false} otherwise
     */
    public boolean areIn(final int minX, final int minY, final int minZ, final int maxX, final int maxY, final int maxZ) {
        return this.minX == minX && this.minY == minY && this.minZ == minZ
            && this.maxX == maxX && this.maxY == maxY && this.maxZ == maxZ;
    }

    public int size() {
        return this.size;
    }

    public BlockPos position(final int index) {
        return this.positions[index];
    }

    public FluidState state(final int index) {
        return this.states[index];
    }

    /**
     * Gets how much of its block a fluid fills
     *
     * @param index
     *     the index of the fluid
     *
     * @return the height, {@code 1.0F} for all of it
     */
    public float height(final int index) {
        return this.heights[index];
    }

    /**
     * Gets how much of its block a fluid fills for a camera in it. Whether what is above it has a sturdy bottom may change
     * without a change of the block where its shape does, so that is always read.
     *
     * @param level
     *     what to read it from if it wasn't asked for yet
     * @param index
     *     the index of the fluid
     *
     * @return the height, {@code 1.0F} for all of it
     */
    public float heightForCamera(final BlockGetter level, final int index) {
        float height = this.cameraHeights[index];
        if (height == 0.0F) {
            height = this.states[index].getHeightForCamera(level, this.positions[index]);
            if (!level.getBlockState(this.positions[index].above()).getBlock().hasDynamicShape()) {
                this.cameraHeights[index] = height;
            }
        }
        return height;
    }

    /**
     * Gets where a fluid flows. What falls also depends on what the blocks next to it look like, which may change without a
     * change of the blocks, so that is always read.
     *
     * @param level
     *     what to read it from if it wasn't asked for yet
     * @param index
     *     the index of the fluid
     *
     * @return the direction
     */
    public Vec3 flow(final BlockGetter level, final int index) {
        Vec3 flow = this.flows[index];
        if (flow == null) {
            flow = this.states[index].getFlow(level, this.positions[index]);
            if (!this.states[index].isFalling()) {
                this.flows[index] = flow;
            }
        }
        return flow;
    }
}
