package io.canvasmc.canvas.world.levelgen;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import net.minecraft.util.Interval;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.generator.ConstantFunction;
import net.minecraft.world.level.levelgen.densityfunction.generator.SimpleDensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.BinaryFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.ClampFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.RangeChoiceFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.UnaryFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.upscale.UpscaleFunction;
import org.jspecify.annotations.Nullable;

/**
 * A density function that is read cell by cell, where a cell is what lies between the places its noises are sampled at.
 * What the corners of a cell hold tells between which two densities all its blocks are, and most often that alone tells
 * they are all solid or all empty, so only the blocks of the other cells are worked out.
 *
 * @implNote The densities of blocks are the same, to the last bit, as the ones its {@link DensitySampler} gives.
 */
public final class CellDensity {
    private static final int CORNERS_AT_ONCE = 16;

    private final Node root;
    private final int nodes;
    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;
    private final int shiftX;
    private final int shiftY;
    private final int shiftZ;

    private CellDensity(final Node root, final Builder builder) {
        this.root = root;
        this.nodes = builder.nodes;
        this.sizeX = builder.sizeX;
        this.sizeY = builder.sizeY;
        this.sizeZ = builder.sizeZ;
        this.shiftX = Mth.log2(this.sizeX);
        this.shiftY = Mth.log2(this.sizeY);
        this.shiftZ = Mth.log2(this.sizeZ);
    }

    /**
     * Makes a density function readable by cell
     *
     * @param function
     *     the function, as it is compiled
     * @param context
     *     what it is compiled with
     * @param uncached
     *     gets what a function caches, or the function itself if it caches nothing
     *
     * @return the function by cell, or {@code null} if it has no cells
     */
    public static @Nullable CellDensity of(
        final DensityFunction function, final DensityFunction.CompileContext context, final UnaryOperator<DensityFunction> uncached
    ) {
        final Builder builder = new Builder(context, uncached);
        final Node root = builder.node(function);
        return builder.unsupported || builder.sizeX == 0 ? null : new CellDensity(root, builder);
    }

    /**
     * Starts reading the densities of a volume
     *
     * @param context
     *     the context to sample with
     * @param volume
     *     the volume, of single blocks
     *
     * @return the densities, or {@code null} if the volume doesn't start and end where cells do, but for its top
     */
    public @Nullable Cells read(final SamplerContext context, final DensityVolume volume) {
        final boolean wholeCells = volume.stepBlockX() == 1 && volume.stepBlockY() == 1 && volume.stepBlockZ() == 1
            && Mth.isMultipleOf(volume.minBlockX(), this.sizeX) && Mth.isMultipleOf(volume.sizeX(), this.sizeX)
            && Mth.isMultipleOf(volume.minBlockY(), this.sizeY)
            && Mth.isMultipleOf(volume.minBlockZ(), this.sizeZ) && Mth.isMultipleOf(volume.sizeZ(), this.sizeZ);
        return wholeCells ? new Cells(this, context, volume) : null;
    }

    /**
     * The densities of a volume, worked out as they are asked for, by one thread.
     */
    public static final class Cells {
        private static final byte UNKNOWN = 0;
        private static final byte SOLID = 1;
        private static final byte EMPTY = 2;
        private static final byte MIXED = 3;

        private final CellDensity density;
        private final SamplerContext context;
        private final DensityVolume volume;
        private final int cellsY;
        private final int cellsZ;
        private final int blocks;
        private final byte[] kinds;
        private final float[] highest;
        private final int[] emptyDownTo;
        private final int[] offsets;
        private float[] densities;
        private int used;

        private final float[] structureBounds = new float[2];
        private final float[] min;
        private final float[] max;
        private final int[] bounded;
        private final DensityBuffer @Nullable [] buffers;
        private final float @Nullable [][] corners;
        private final boolean[] cornersKnown;
        private final int cornerParts;
        private int cell = -1;
        private int cellX;
        private int cellY;
        private int cellZ;

        private Cells(final CellDensity density, final SamplerContext context, final DensityVolume volume) {
            this.density = density;
            this.context = context;
            this.cellsY = Mth.positiveCeilDiv(volume.sizeY(), density.sizeY);
            this.volume = new DensityVolume(
                volume.sizeX(), this.cellsY * density.sizeY, volume.sizeZ(), volume.minBlockX(), volume.minBlockY(), volume.minBlockZ()
            );
            this.cellsZ = volume.sizeZ() / density.sizeZ;
            this.blocks = density.sizeX * density.sizeY * density.sizeZ;
            final int cells = volume.sizeX() / density.sizeX * this.cellsY * this.cellsZ;
            this.kinds = new byte[cells];
            this.highest = new float[cells];
            this.emptyDownTo = new int[cells];
            this.offsets = new int[cells];
            this.densities = new float[32 * this.blocks];
            this.min = new float[density.nodes];
            this.max = new float[density.nodes];
            this.bounded = new int[density.nodes];
            Arrays.fill(this.bounded, -1);
            Arrays.fill(this.offsets, -1);
            this.buffers = new DensityBuffer[density.nodes];
            this.corners = new float[density.nodes][];
            this.cornerParts = this.cellsY / CORNERS_AT_ONCE + 1;
            this.cornersKnown = new boolean[density.nodes * this.cornerParts];
        }

        /**
         * Gets the cell a block is in
         *
         * @param x
         *     how far the block is from the start of the volume
         * @param y
         *     how far the block is from the bottom of the volume
         * @param z
         *     how far the block is from the start of the volume
         *
         * @return the cell, where the cell above it is the next one
         */
        public int cellOf(final int x, final int y, final int z) {
            return (y >> this.density.shiftY) + ((z >> this.density.shiftZ) + (x >> this.density.shiftX) * this.cellsZ) * this.cellsY;
        }

        /**
         * Gets the highest block of the cell a block is in
         *
         * @param y
         *     how far the block is from the bottom of the volume
         *
         * @return how far the highest block is from the bottom of the volume
         */
        public int topOfCell(final int y) {
            return y | this.density.sizeY - 1;
        }

        /**
         * Gets the lowest block of the cell a block is in
         *
         * @param y
         *     how far the block is from the bottom of the volume
         *
         * @return how far the lowest block is from it
         */
        public int bottomOfCell(final int y) {
            return y & -this.density.sizeY;
        }

        /**
         * Gets if all blocks of a cell have a density above zero
         *
         * @param cell
         *     the cell
         *
         * @return if they have
         */
        public boolean solid(final int cell) {
            return this.kind(cell) == SOLID;
        }

        /**
         * Gets if no block of a cell has a density above zero
         *
         * @param cell
         *     the cell
         *
         * @return if none has
         */
        public boolean empty(final int cell) {
            return this.kind(cell) == EMPTY;
        }

        /**
         * Gets a density that no block of a cell is above
         *
         * @param cell
         *     the cell
         *
         * @return the density
         */
        public float highest(final int cell) {
            this.kind(cell);
            return this.highest[cell];
        }

        /**
         * Gets the density of a block
         *
         * @param x
         *     how far the block is from the start of the volume
         * @param y
         *     how far the block is from the bottom of the volume
         * @param z
         *     how far the block is from the start of the volume
         *
         * @return the density
         */
        public float at(final int x, final int y, final int z) {
            final int cell = this.cellOf(x, y, z);
            int offset = this.offsets[cell];
            if (offset < 0) {
                offset = this.work(cell);
            }
            final int inCellX = x & this.density.sizeX - 1;
            final int inCellY = y & this.density.sizeY - 1;
            final int inCellZ = z & this.density.sizeZ - 1;
            return this.densities[offset + inCellY + ((inCellZ + (inCellX << this.density.shiftZ)) << this.density.shiftY)];
        }

        /**
         * Gets how far down no block has a density above zero
         *
         * @param x
         *     how far the block to start at is from the start of the volume
         * @param y
         *     how far the block to start at is from the bottom of the volume
         * @param z
         *     how far the block to start at is from the start of the volume
         *
         * @return the lowest such block, which is above the one to start at if that one has a density above zero
         */
        public int emptyDownTo(final int x, final int y, final int z) {
            int lowest = y + 1;
            while (lowest > 0) {
                final int cell = this.cellOf(x, lowest - 1, z);
                if (this.empty(cell)) {
                    lowest = this.emptyCellsDownTo(cell) << this.density.shiftY;
                    continue;
                }

                final int bottom = lowest - 1 & -this.density.sizeY;
                while (lowest > bottom && this.at(x, lowest - 1, z) <= 0.0F) {
                    lowest--;
                }
                if (lowest > bottom) {
                    break;
                }
            }
            return lowest;
        }

        private int emptyCellsDownTo(final int cell) {
            int known = this.emptyDownTo[cell];
            if (known == 0) {
                final int bottom = cell - cell % this.cellsY;
                int lowest = cell;
                while (lowest > bottom && this.empty(lowest - 1)) {
                    lowest--;
                }
                known = lowest - bottom + 1;
                for (int above = lowest; above <= cell; above++) {
                    this.emptyDownTo[above] = known;
                }
            }
            return known - 1;
        }

        private byte kind(final int cell) {
            byte kind = this.kinds[cell];
            if (kind == UNKNOWN) {
                this.moveTo(cell);
                final Node root = this.density.root;
                root.bound(this);
                this.highest[cell] = this.max[root.id];
                kind = this.min[root.id] > 0.0F ? SOLID : this.max[root.id] <= 0.0F ? EMPTY : MIXED;
                this.kinds[cell] = kind;
            }
            return kind;
        }

        private int work(final int cell) {
            this.moveTo(cell);
            final Node root = this.density.root;
            root.bound(this);
            final float[] values = root.work(this);
            final int offset = this.used;
            if (offset + this.blocks > this.densities.length) {
                this.densities = Arrays.copyOf(this.densities, this.densities.length * 2);
            }
            System.arraycopy(values, 0, this.densities, offset, this.blocks);
            this.used += this.blocks;
            this.offsets[cell] = offset;
            return offset;
        }

        private void moveTo(final int cell) {
            this.cell = cell;
            this.cellY = cell % this.cellsY;
            final int column = cell / this.cellsY;
            this.cellZ = column % this.cellsZ;
            this.cellX = column / this.cellsZ;
        }

        private float[] buffer(final int id) {
            DensityBuffer buffer = this.buffers[id];
            if (buffer == null) {
                this.buffers[id] = buffer = DensityBuffer.createUnpooled(this.blocks);
            }
            return buffer.values;
        }

        private DensityVolume cellVolume() {
            return new DensityVolume(
                this.density.sizeX, this.density.sizeY, this.density.sizeZ, this.minBlockX(), this.minBlockY(), this.minBlockZ()
            );
        }

        private int minBlockX() {
            return this.volume.minBlockX() + this.cellX * this.density.sizeX;
        }

        private int minBlockY() {
            return this.volume.minBlockY() + this.cellY * this.density.sizeY;
        }

        private int minBlockZ() {
            return this.volume.minBlockZ() + this.cellZ * this.density.sizeZ;
        }

        private float[] corners(final Upscale node) {
            float[] corners = this.corners[node.id];
            if (corners == null) {
                this.corners[node.id] = corners = new float[(this.volume.sizeX() / this.density.sizeX + 1) * (this.cellsY + 1) * (this.cellsZ + 1)];
            }
            final int first = this.cellY / CORNERS_AT_ONCE;
            final int last = (this.cellY + 1) / CORNERS_AT_ONCE;
            if (!this.cornersKnown[node.id * this.cornerParts + first]) {
                this.sampleCorners(node, corners, first);
            }
            if (!this.cornersKnown[node.id * this.cornerParts + last]) {
                this.sampleCorners(node, corners, last);
            }
            return corners;
        }

        private void sampleCorners(final Upscale node, final float[] corners, final int part) {
            final int height = this.cellsY + 1;
            final int minY = part * CORNERS_AT_ONCE;
            final int sizeY = Math.min(CORNERS_AT_ONCE, height - minY);
            final DensityVolume cornerVolume = new DensityVolume(
                this.volume.sizeX() / this.density.sizeX + 1,
                sizeY,
                this.cellsZ + 1,
                this.volume.minBlockX(),
                this.volume.minBlockY() + minY * this.density.sizeY,
                this.volume.minBlockZ(),
                this.density.sizeX,
                this.density.sizeY,
                this.density.sizeZ
            );
            try (ScopedDensityBuffer sampled = this.context.acquireBuffer(cornerVolume)) {
                node.input.sampleVolume(this.context, sampled, cornerVolume);
                for (int from = 0, to = minY; from < cornerVolume.size(); from += sizeY, to += height) {
                    System.arraycopy(sampled.values, from, corners, to, sizeY);
                }
            }
            this.cornersKnown[node.id * this.cornerParts + part] = true;
        }
    }

    private static final class Builder {
        private final DensityFunction.CompileContext context;
        private final UnaryOperator<DensityFunction> uncached;
        private final Map<DensityFunction, Node> shared = new IdentityHashMap<>();
        private boolean unsupported;
        private int nodes;
        private int sizeX;
        private int sizeY;
        private int sizeZ;

        private Builder(final DensityFunction.CompileContext context, final UnaryOperator<DensityFunction> uncached) {
            this.context = context;
            this.uncached = uncached;
        }

        private Node node(final DensityFunction function) {
            Node node = this.shared.get(function);
            if (node == null) {
                node = this.create(function);
                this.shared.put(function, node);
            }
            return node;
        }

        private Node create(final DensityFunction function) {
            final DensityFunction uncached = this.uncached.apply(function);
            if (uncached != function) {
                return this.node(uncached);
            }

            return switch (function) {
                case final ConstantFunction constant -> this.constant(constant.value());
                case final SimpleDensityFunction simple when simple == SimpleDensityFunction.BEARDIFIER -> new Structures(this, this.sampler(function));
                case final UpscaleFunction upscale -> this.upscale(upscale);
                case final UnaryFunction unary when Unary.supports(unary.type()) -> new Unary(this, unary.type(), this.node(unary.input()));
                case final ClampFunction clamp -> new Clamp(this, this.node(clamp.input()), clamp.min(), clamp.max());
                case final BinaryFunction binary when Binary.supports(binary) -> new Binary(
                    this, binary.type(), this.node(binary.left()), this.node(binary.right())
                );
                case final RangeChoiceFunction choice -> new Choice(
                    this, this.node(choice.input()), choice.minInclusive(), choice.maxExclusive(), this.node(choice.whenInRange()), this.node(choice.whenOutOfRange())
                );
                default -> this.other(function);
            };
        }

        private Node constant(final float value) {
            return new Constant(this, value);
        }

        private Node upscale(final UpscaleFunction upscale) {
            final UpscaleFunction.Axis x = upscale.x();
            final UpscaleFunction.Axis y = upscale.y();
            final UpscaleFunction.Axis z = upscale.z();
            if (this.sizeX == 0) {
                this.sizeX = x.cellSize();
                this.sizeY = y.cellSize();
                this.sizeZ = z.cellSize();
            }
            this.unsupported |= x.mode() != UpscaleFunction.Mode.INTERPOLATE_LINEAR
                || y.mode() != UpscaleFunction.Mode.INTERPOLATE_LINEAR
                || z.mode() != UpscaleFunction.Mode.INTERPOLATE_LINEAR
                || x.cellSize() != this.sizeX || y.cellSize() != this.sizeY || z.cellSize() != this.sizeZ
                || this.sizeX == 1 || this.sizeY == 1 || this.sizeZ == 1
                || !Mth.isPowerOfTwo(this.sizeX) || !Mth.isPowerOfTwo(this.sizeY) || !Mth.isPowerOfTwo(this.sizeZ);
            return new Upscale(this, this.sampler(upscale.input()), this.sizeX, this.sizeY, this.sizeZ);
        }

        private Node other(final DensityFunction function) {
            this.unsupported |= this.hasCells(function);
            final Interval range = function.range();
            return function.domainAxes() == DensityFunction.AXIS_Y
                ? new Heights(this, this.sampler(function))
                : new Other(this, this.sampler(function), range.min(), range.max());
        }

        private boolean hasCells(final DensityFunction function) {
            if (function instanceof UpscaleFunction) {
                return true;
            }

            final List<DensityFunction> children = new ArrayList<>();
            final DensityFunction uncached = this.uncached.apply(function);
            if (uncached == function) {
                function.rewriteChildren(child -> {
                    children.add(child);
                    return child;
                });
            } else {
                children.add(uncached);
            }
            for (final DensityFunction child : children) {
                if (this.hasCells(child)) {
                    return true;
                }
            }
            return false;
        }

        private DensitySampler sampler(final DensityFunction function) {
            return function.compileSampler(this.context);
        }
    }

    private abstract static class Node {
        final int id;

        Node(final Builder builder) {
            this.id = builder.nodes++;
        }

        /**
         * Finds between which two densities the blocks of the current cell are
         */
        final void bound(final Cells cells) {
            if (cells.bounded[this.id] != cells.cell) {
                cells.bounded[this.id] = cells.cell;
                this.findBounds(cells);
            }
        }

        /**
         * Works out the densities of the blocks of the current cell
         */
        final float[] work(final Cells cells) {
            this.bound(cells);
            return this.find(cells);
        }

        abstract void findBounds(Cells cells);

        abstract float[] find(Cells cells);

        final void bounds(final Cells cells, final float min, final float max) {
            cells.min[this.id] = min;
            cells.max[this.id] = max;
        }

        final float min(final Cells cells) {
            return cells.min[this.id];
        }

        final float max(final Cells cells) {
            return cells.max[this.id];
        }
    }

    private static final class Constant extends Node {
        private final float value;

        private Constant(final Builder builder, final float value) {
            super(builder);
            this.value = value;
        }

        @Override
        void findBounds(final Cells cells) {
            this.bounds(cells, this.value, this.value);
        }

        @Override
        float[] find(final Cells cells) {
            final float[] out = cells.buffer(this.id);
            if (out[0] != this.value) {
                Arrays.fill(out, this.value);
            }
            return out;
        }
    }

    /**
     * What is only different from height to height
     */
    private static final class Heights extends Node {
        private final DensitySampler sampler;

        private Heights(final Builder builder, final DensitySampler sampler) {
            super(builder);
            this.sampler = sampler;
        }

        private float[] column(final Cells cells) {
            float[] column = cells.corners[this.id];
            if (column == null) {
                final DensityVolume volume = new DensityVolume(
                    1, cells.volume.sizeY(), 1, cells.volume.minBlockX(), cells.volume.minBlockY(), cells.volume.minBlockZ()
                );
                final DensityBuffer buffer = DensityBuffer.createUnpooled(volume.size());
                this.sampler.sampleVolume(cells.context, buffer, volume);
                cells.corners[this.id] = column = buffer.values;
            }
            return column;
        }

        @Override
        void findBounds(final Cells cells) {
            final float[] column = this.column(cells);
            final int from = cells.cellY * cells.density.sizeY;
            float min = column[from];
            float max = min;
            for (int y = from + 1; y < from + cells.density.sizeY; y++) {
                min = Math.min(min, column[y]);
                max = Math.max(max, column[y]);
            }
            this.bounds(cells, min, max);
        }

        @Override
        float[] find(final Cells cells) {
            final float[] column = this.column(cells);
            final float[] out = cells.buffer(this.id);
            final int sizeY = cells.density.sizeY;
            for (int i = 0; i < out.length; i += sizeY) {
                System.arraycopy(column, cells.cellY * sizeY, out, i, sizeY);
            }
            return out;
        }
    }

    private static final class Other extends Node {
        private final DensitySampler sampler;
        private final float lowest;
        private final float highest;

        private Other(final Builder builder, final DensitySampler sampler, final float lowest, final float highest) {
            super(builder);
            this.sampler = sampler;
            this.lowest = Float.isNaN(lowest) ? Float.NEGATIVE_INFINITY : lowest;
            this.highest = Float.isNaN(highest) ? Float.POSITIVE_INFINITY : highest;
        }

        @Override
        void findBounds(final Cells cells) {
            this.bounds(cells, this.lowest, this.highest);
        }

        @Override
        float[] find(final Cells cells) {
            final float[] out = cells.buffer(this.id);
            this.sampler.sampleVolume(cells.context, cells.buffers[this.id], cells.cellVolume());
            return out;
        }
    }

    private static final class Structures extends Node {
        private final DensitySampler sampler;

        private Structures(final Builder builder, final DensitySampler sampler) {
            super(builder);
            this.sampler = sampler;
        }

        @Override
        void findBounds(final Cells cells) {
            final Beardifier structures = cells.context.getField(Beardifier.CONTEXT_KEY);
            final int minX = cells.minBlockX();
            final int minY = cells.minBlockY();
            final int minZ = cells.minBlockZ();
            if (structures == null) {
                this.bounds(cells, 0.0F, 0.0F);
                return;
            }

            final float[] bounds = cells.structureBounds;
            structures.canvas$bound(
                minX, minY, minZ, minX + cells.density.sizeX - 1, minY + cells.density.sizeY - 1, minZ + cells.density.sizeZ - 1, bounds
            );
            this.bounds(cells, bounds[0], bounds[1]);
        }

        @Override
        float[] find(final Cells cells) {
            final float[] out = cells.buffer(this.id);
            final Beardifier structures = cells.context.getField(Beardifier.CONTEXT_KEY);
            if (structures == null || !structures.canvas$sampleBox(
                out, cells.minBlockX(), cells.minBlockY(), cells.minBlockZ(), cells.density.sizeX, cells.density.sizeY, cells.density.sizeZ
            )) {
                this.sampler.sampleVolume(cells.context, cells.buffers[this.id], cells.cellVolume());
            }
            return out;
        }
    }

    private static final class Upscale extends Node {
        private final DensitySampler input;
        private final float[] partsX;
        private final float[] partsZ;
        private final float[] heights;

        private Upscale(final Builder builder, final DensitySampler input, final int sizeX, final int sizeY, final int sizeZ) {
            super(builder);
            this.input = input;
            this.partsX = parts(sizeX);
            this.partsZ = parts(sizeZ);
            this.heights = new float[sizeY];
            for (int y = 0; y < sizeY; y++) {
                this.heights[y] = y;
            }
        }

        private static float[] parts(final int size) {
            final float[] parts = new float[size];
            for (int i = 0; i < size; i++) {
                parts[i] = (float) i / size;
            }
            return parts;
        }

        @Override
        void findBounds(final Cells cells) {
            final float[] corners = cells.corners(this);
            final int strideZ = cells.cellsY + 1;
            final int strideX = strideZ * (cells.cellsZ + 1);
            final int i00 = cells.cellY + cells.cellZ * strideZ + cells.cellX * strideX;
            final int i01 = i00 + strideZ;
            final int i10 = i00 + strideX;
            final int i11 = i10 + strideZ;
            final float min = Math.min(
                Math.min(Math.min(corners[i00], corners[i00 + 1]), Math.min(corners[i01], corners[i01 + 1])),
                Math.min(Math.min(corners[i10], corners[i10 + 1]), Math.min(corners[i11], corners[i11 + 1]))
            );
            final float max = Math.max(
                Math.max(Math.max(corners[i00], corners[i00 + 1]), Math.max(corners[i01], corners[i01 + 1])),
                Math.max(Math.max(corners[i10], corners[i10 + 1]), Math.max(corners[i11], corners[i11 + 1]))
            );
            // what is between the corners may be rounded past them
            final float rounding = Math.max(Math.abs(min), Math.abs(max)) * 1.0E-5F + 1.0E-6F;
            this.bounds(cells, min - rounding, max + rounding);
        }

        @Override
        float[] find(final Cells cells) {
            final float[] corners = cells.corners(this);
            final float[] out = cells.buffer(this.id);
            final int strideZ = cells.cellsY + 1;
            final int strideX = strideZ * (cells.cellsZ + 1);
            final int i00 = cells.cellY + cells.cellZ * strideZ + cells.cellX * strideX;
            final int i01 = i00 + strideZ;
            final int i10 = i00 + strideX;
            final int i11 = i10 + strideZ;
            final int sizeY = this.heights.length;
            final float heightPart = 1.0F / sizeY;
            int i = 0;
            for (final float x : this.partsX) {
                final float low0 = (1.0F - x) * corners[i00] + x * corners[i10];
                final float high0 = (1.0F - x) * corners[i00 + 1] + x * corners[i10 + 1];
                final float low1 = (1.0F - x) * corners[i01] + x * corners[i11];
                final float high1 = (1.0F - x) * corners[i01 + 1] + x * corners[i11 + 1];
                for (final float z : this.partsZ) {
                    final float low = (1.0F - z) * low0 + z * low1;
                    final float high = (1.0F - z) * high0 + z * high1;
                    final float step = (high - low) * heightPart;
                    for (int y = 0; y < sizeY; y++) {
                        out[i + y] = low + step * this.heights[y];
                    }
                    i += sizeY;
                }
            }
            return out;
        }
    }

    private static final class Unary extends Node {
        private final UnaryFunction.Type type;
        private final Node input;

        private Unary(final Builder builder, final UnaryFunction.Type type, final Node input) {
            super(builder);
            this.type = type;
            this.input = input;
        }

        private static boolean supports(final UnaryFunction.Type type) {
            return switch (type) {
                case ABS, SQUARE, CUBE, HALF_NEGATIVE, QUARTER_NEGATIVE, NEGATE, SQUEEZE -> true;
                default -> false;
            };
        }

        private static float squeeze(final float value) {
            final float clamped = Math.clamp(value, -1.0F, 1.0F);
            return clamped / 2.0F - Mth.cube(clamped) / 24.0F;
        }

        @Override
        void findBounds(final Cells cells) {
            this.input.bound(cells);
            final float min = this.input.min(cells);
            final float max = this.input.max(cells);
            switch (this.type) {
                case ABS -> this.bounds(cells, Math.max(0.0F, Math.max(min, -max)), Math.max(-min, max));
                case SQUARE -> {
                    final float least = Math.max(0.0F, Math.max(min, -max));
                    final float most = Math.max(-min, max);
                    this.bounds(cells, least * least, most * most);
                }
                case CUBE -> this.bounds(cells, Mth.cube(min), Mth.cube(max));
                case HALF_NEGATIVE -> this.bounds(cells, min > 0.0F ? min : min * 0.5F, max > 0.0F ? max : max * 0.5F);
                case QUARTER_NEGATIVE -> this.bounds(cells, min > 0.0F ? min : min * 0.25F, max > 0.0F ? max : max * 0.25F);
                case NEGATE -> this.bounds(cells, -max, -min);
                case SQUEEZE -> this.bounds(cells, squeeze(min) - 1.0E-6F, squeeze(max) + 1.0E-6F);
                default -> throw new IllegalStateException();
            }
        }

        @Override
        float[] find(final Cells cells) {
            final float[] in = this.input.work(cells);
            final float[] out = cells.buffer(this.id);
            switch (this.type) {
                case ABS -> {
                    for (int i = 0; i < out.length; i++) {
                        out[i] = Math.abs(in[i]);
                    }
                }
                case SQUARE -> {
                    for (int i = 0; i < out.length; i++) {
                        out[i] = Mth.square(in[i]);
                    }
                }
                case CUBE -> {
                    for (int i = 0; i < out.length; i++) {
                        out[i] = Mth.cube(in[i]);
                    }
                }
                case HALF_NEGATIVE -> leak(in, out, 0.5F);
                case QUARTER_NEGATIVE -> leak(in, out, 0.25F);
                case NEGATE -> {
                    for (int i = 0; i < out.length; i++) {
                        out[i] = -in[i];
                    }
                }
                case SQUEEZE -> {
                    for (int i = 0; i < out.length; i++) {
                        out[i] = squeeze(in[i]);
                    }
                }
                default -> throw new IllegalStateException();
            }
            return out;
        }

        private static void leak(final float[] in, final float[] out, final float negativeFactor) {
            for (int i = 0; i < out.length; i++) {
                out[i] = in[i] > 0.0F ? in[i] : in[i] * negativeFactor;
            }
        }
    }

    private static final class Clamp extends Node {
        private final Node input;
        private final float lowest;
        private final float highest;

        private Clamp(final Builder builder, final Node input, final float lowest, final float highest) {
            super(builder);
            this.input = input;
            this.lowest = lowest;
            this.highest = highest;
        }

        @Override
        void findBounds(final Cells cells) {
            this.input.bound(cells);
            this.bounds(cells, Math.clamp(this.input.min(cells), this.lowest, this.highest), Math.clamp(this.input.max(cells), this.lowest, this.highest));
        }

        @Override
        float[] find(final Cells cells) {
            final float[] in = this.input.work(cells);
            final float[] out = cells.buffer(this.id);
            for (int i = 0; i < out.length; i++) {
                out[i] = Math.clamp(in[i], this.lowest, this.highest);
            }
            return out;
        }
    }

    private static final class Binary extends Node {
        private final BinaryFunction.Type type;
        private final Node left;
        private final Node right;

        private Binary(final Builder builder, final BinaryFunction.Type type, final Node left, final Node right) {
            super(builder);
            this.type = type;
            this.left = left;
            this.right = right;
        }

        private static boolean supports(final BinaryFunction binary) {
            return binary.type() != BinaryFunction.Type.DIV;
        }

        @Override
        void findBounds(final Cells cells) {
            this.left.bound(cells);
            final float leftMin = this.left.min(cells);
            final float leftMax = this.left.max(cells);
            if (this.type == BinaryFunction.Type.MIN && leftMax <= 0.0F) {
                // empty already, whatever the other side is
                this.bounds(cells, Float.NEGATIVE_INFINITY, leftMax);
                return;
            }

            this.right.bound(cells);
            final float rightMin = this.right.min(cells);
            final float rightMax = this.right.max(cells);
            switch (this.type) {
                case ADD -> this.bounds(cells, leftMin + rightMin, leftMax + rightMax);
                case SUB -> this.bounds(cells, leftMin - rightMax, leftMax - rightMin);
                case MUL -> {
                    final float a = leftMin * rightMin;
                    final float b = leftMin * rightMax;
                    final float c = leftMax * rightMin;
                    final float d = leftMax * rightMax;
                    this.bounds(cells, Math.min(Math.min(a, b), Math.min(c, d)), Math.max(Math.max(a, b), Math.max(c, d)));
                }
                case MIN -> this.bounds(cells, Math.min(leftMin, rightMin), Math.min(leftMax, rightMax));
                case MAX -> this.bounds(cells, Math.max(leftMin, rightMin), Math.max(leftMax, rightMax));
                default -> throw new IllegalStateException();
            }
        }

        @Override
        float[] find(final Cells cells) {
            this.right.bound(cells);
            if (this.type == BinaryFunction.Type.MIN) {
                if (this.left.max(cells) <= this.right.min(cells)) {
                    return this.left.work(cells);
                }
                if (this.right.max(cells) <= this.left.min(cells)) {
                    return this.right.work(cells);
                }
            } else if (this.type == BinaryFunction.Type.MAX) {
                if (this.left.min(cells) >= this.right.max(cells)) {
                    return this.left.work(cells);
                }
                if (this.right.min(cells) >= this.left.max(cells)) {
                    return this.right.work(cells);
                }
            }

            final float[] first = this.left.work(cells);
            final float[] second = this.right.work(cells);
            final float[] out = cells.buffer(this.id);
            switch (this.type) {
                case ADD -> {
                    for (int i = 0; i < out.length; i++) {
                        out[i] = first[i] + second[i];
                    }
                }
                case SUB -> {
                    for (int i = 0; i < out.length; i++) {
                        out[i] = first[i] - second[i];
                    }
                }
                case MUL -> {
                    for (int i = 0; i < out.length; i++) {
                        out[i] = first[i] * second[i];
                    }
                }
                case MIN -> {
                    for (int i = 0; i < out.length; i++) {
                        out[i] = Math.min(first[i], second[i]);
                    }
                }
                case MAX -> {
                    for (int i = 0; i < out.length; i++) {
                        out[i] = Math.max(first[i], second[i]);
                    }
                }
                default -> throw new IllegalStateException();
            }
            return out;
        }
    }

    private static final class Choice extends Node {
        private final Node input;
        private final float minInclusive;
        private final float maxExclusive;
        private final Node whenInRange;
        private final Node whenOutOfRange;

        private Choice(
            final Builder builder, final Node input, final float minInclusive, final float maxExclusive, final Node whenInRange, final Node whenOutOfRange
        ) {
            super(builder);
            this.input = input;
            this.minInclusive = minInclusive;
            this.maxExclusive = maxExclusive;
            this.whenInRange = whenInRange;
            this.whenOutOfRange = whenOutOfRange;
        }

        private @Nullable Node onlyChoice(final Cells cells) {
            final float min = this.input.min(cells);
            final float max = this.input.max(cells);
            if (min >= this.minInclusive && max < this.maxExclusive) {
                return this.whenInRange;
            }
            return max < this.minInclusive || min >= this.maxExclusive ? this.whenOutOfRange : null;
        }

        @Override
        void findBounds(final Cells cells) {
            this.input.bound(cells);
            final Node only = this.onlyChoice(cells);
            if (only != null) {
                only.bound(cells);
                this.bounds(cells, only.min(cells), only.max(cells));
                return;
            }

            this.whenInRange.bound(cells);
            this.whenOutOfRange.bound(cells);
            this.bounds(
                cells,
                Math.min(this.whenInRange.min(cells), this.whenOutOfRange.min(cells)),
                Math.max(this.whenInRange.max(cells), this.whenOutOfRange.max(cells))
            );
        }

        @Override
        float[] find(final Cells cells) {
            final Node only = this.onlyChoice(cells);
            if (only != null) {
                return only.work(cells);
            }

            final float[] in = this.input.work(cells);
            final float[] inRange = this.whenInRange.work(cells);
            final float[] outOfRange = this.whenOutOfRange.work(cells);
            final float[] out = cells.buffer(this.id);
            for (int i = 0; i < out.length; i++) {
                out[i] = in[i] >= this.minInclusive && in[i] < this.maxExclusive ? inRange[i] : outOfRange[i];
            }
            return out;
        }
    }
}
