package io.canvasmc.canvas.world.levelgen;

import java.util.Arrays;
import net.minecraft.core.Holder;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.chunk.CarverOutput;
import net.minecraft.world.level.chunk.CarvingMask;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.RandomSupport;
import net.minecraft.world.level.levelgen.VerticalAnchor;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.carver.CaveWorldCarver;
import net.minecraft.world.level.levelgen.carver.WorldCarver;

/**
 * Where the caves that start in one chunk lead, which is the same for each of the chunks they may reach. Everything that
 * depends on the chunk being carved is left to {@link #carve(ChunkPos, CarverOutput)}
 */
public final class CaveWalks implements CarverOutput {

    /**
     * How many chunks are kept for each world, a power of two: several times what one chunk needs
     */
    public static final int KEPT = 1 << 11;
    private static final WorldCarver[] NO_CARVERS = {};
    private static final int WALK_INTS = 8;
    private static final int WALK_DOUBLES = 4;

    private final int chunkX;
    private final int chunkZ;
    private final BiomeGenerationSettings biome;
    private final VerticalAnchor.Context context;
    // those that start here, but aren't caves, with the numbers of their seeds
    private WorldCarver[] others = NO_CARVERS;
    private int[] otherSeeds = {};

    private int walks;
    // for each walk: its first step, the walk after all that branch off of it, its length (none for rooms), how many steps carve, and the
    // lowest and highest x and z that it and all that branch off of it may carve
    private int[] walkInts = {};
    // for each walk: thickness, vertical scale and both radius multipliers; rooms have their radii as the last two
    private double[] walkDoubles = {};
    private double[] floors = {};
    private int steps;
    private double[] positions = {};
    private short[] numbers = {};
    private double floor;
    private int minX = Integer.MAX_VALUE;
    private int maxX = Integer.MIN_VALUE;
    private int minZ = Integer.MAX_VALUE;
    private int maxZ = Integer.MIN_VALUE;

    private CaveWalks(final int chunkX, final int chunkZ, final BiomeGenerationSettings biome, final VerticalAnchor.Context context) {
        this.chunkX = chunkX;
        this.chunkZ = chunkZ;
        this.biome = biome;
        this.context = context;
    }

    /**
     * Gets which of the {@link #KEPT} places the walks of a chunk are kept at
     *
     * @param chunkX
     *     the x coordinate of the chunk
     * @param chunkZ
     *     the z coordinate of the chunk
     *
     * @return the place, which chunks near each other don't share
     */
    public static int slot(final int chunkX, final int chunkZ) {
        return (chunkX & 31) << 6 | chunkZ & 63;
    }

    /**
     * Gets if these are the walks of a chunk
     *
     * @param chunkX
     *     the x coordinate of the chunk
     * @param chunkZ
     *     the z coordinate of the chunk
     * @param biome
     *     what its biome generates
     * @param context
     *     the heights of the world
     *
     * @return whether they are
     */
    public boolean are(final int chunkX, final int chunkZ, final BiomeGenerationSettings biome, final VerticalAnchor.Context context) {
        return this.chunkX == chunkX && this.chunkZ == chunkZ && this.biome == biome && this.context.equals(context);
    }

    /**
     * Follows the caves that start in a chunk
     *
     * @param seed
     *     the seed of the world
     * @param source
     *     the chunk
     * @param biome
     *     what its biome generates
     * @param context
     *     the heights of the world
     *
     * @return where they lead
     */
    public static CaveWalks follow(final long seed, final ChunkPos source, final BiomeGenerationSettings biome, final VerticalAnchor.Context context) {
        final CaveWalks walks = new CaveWalks(source.x(), source.z(), biome, context);
        final WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(RandomSupport.generateUniqueSeed()));
        int index = 0;
        for (final Holder<WorldCarver> holder : biome.getCarvers()) {
            final WorldCarver carver = holder.value();
            random.setLargeFeatureSeed(seed + index, source.x(), source.z());
            if (carver.isStartChunk(random)) {
                if (carver instanceof final CaveWorldCarver cave) {
                    cave.carve(context, random, source, source, walks);
                } else {
                    final int count = walks.others.length;
                    walks.others = Arrays.copyOf(walks.others, count + 1);
                    walks.others[count] = carver;
                    walks.otherSeeds = Arrays.copyOf(walks.otherSeeds, count + 1);
                    walks.otherSeeds[count] = index;
                }
            }
            index++;
        }
        walks.positions = Arrays.copyOf(walks.positions, walks.steps * 3);
        walks.numbers = Arrays.copyOf(walks.numbers, walks.steps);
        for (int walk = 0; walk < walks.walks; walk = walks.walkInts[walk * WALK_INTS + 1]) {
            walks.minX = Math.min(walks.minX, walks.walkInts[walk * WALK_INTS + 4]);
            walks.maxX = Math.max(walks.maxX, walks.walkInts[walk * WALK_INTS + 5]);
            walks.minZ = Math.min(walks.minZ, walks.walkInts[walk * WALK_INTS + 6]);
            walks.maxZ = Math.max(walks.maxZ, walks.walkInts[walk * WALK_INTS + 7]);
        }
        return walks;
    }

    /**
     * Sets the floor of the cave whose walks are added next
     *
     * @param floor
     *     how low it is, as a part of the radius
     */
    public void floor(final double floor) {
        this.floor = floor;
    }

    /**
     * Adds a room
     *
     * @param x
     *     the x coordinate of its middle
     * @param y
     *     the y coordinate of its middle
     * @param z
     *     the z coordinate of its middle
     * @param horizontalRadius
     *     its horizontal radius
     * @param verticalRadius
     *     its vertical radius
     */
    public void room(final double x, final double y, final double z, final double horizontalRadius, final double verticalRadius) {
        final int walk = this.begin(0.0F, 0, 0.0, horizontalRadius, verticalRadius);
        this.step(x, y, z, 0);
        this.end(walk);
    }

    /**
     * Begins a walk
     *
     * @param thickness
     *     how thick it is
     * @param length
     *     how many steps it has
     * @param verticalScale
     *     how high it is for its width
     * @param horizontalMultiplier
     *     what its horizontal radius is multiplied by
     * @param verticalMultiplier
     *     what its vertical radius is multiplied by
     *
     * @return the walk, to be ended once it and all that branch off of it are walked
     */
    public int begin(final float thickness, final int length, final double verticalScale, final double horizontalMultiplier, final double verticalMultiplier) {
        final int walk = this.walks++;
        if (this.floors.length <= walk) {
            final int size = Math.max(4, walk * 2);
            this.walkInts = Arrays.copyOf(this.walkInts, size * WALK_INTS);
            this.walkDoubles = Arrays.copyOf(this.walkDoubles, size * WALK_DOUBLES);
            this.floors = Arrays.copyOf(this.floors, size);
        }
        this.walkInts[walk * WALK_INTS] = this.steps;
        this.walkInts[walk * WALK_INTS + 2] = length;
        this.walkDoubles[walk * WALK_DOUBLES] = thickness;
        this.walkDoubles[walk * WALK_DOUBLES + 1] = verticalScale;
        this.walkDoubles[walk * WALK_DOUBLES + 2] = horizontalMultiplier;
        this.walkDoubles[walk * WALK_DOUBLES + 3] = verticalMultiplier;
        this.floors[walk] = this.floor;
        return walk;
    }

    /**
     * Adds a step that carves to the last walk
     *
     * @param x
     *     the x coordinate it is at
     * @param y
     *     the y coordinate it is at
     * @param z
     *     the z coordinate it is at
     * @param number
     *     the number of the step
     */
    public void step(final double x, final double y, final double z, final int number) {
        if (this.numbers.length == this.steps) {
            final int size = Math.max(128, this.steps * 2);
            this.positions = Arrays.copyOf(this.positions, size * 3);
            this.numbers = Arrays.copyOf(this.numbers, size);
        }
        this.positions[this.steps * 3] = x;
        this.positions[this.steps * 3 + 1] = y;
        this.positions[this.steps * 3 + 2] = z;
        this.numbers[this.steps++] = (short) number;
        this.walkInts[(this.walks - 1) * WALK_INTS + 3]++;
    }

    /**
     * Ends a walk
     *
     * @param walk
     *     the walk
     */
    public void end(final int walk) {
        final int at = walk * WALK_INTS;
        this.walkInts[at + 1] = this.walks;
        int minX = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxZ = Integer.MIN_VALUE;
        final int from = this.walkInts[at];
        for (int step = from; step < from + this.walkInts[at + 3]; step++) {
            final double x = this.positions[step * 3];
            final double z = this.positions[step * 3 + 2];
            final double radius = this.radius(walk, step) * this.walkDoubles[walk * WALK_DOUBLES + 2];
            minX = Math.min(minX, Mth.floor(x - radius) - 1);
            maxX = Math.max(maxX, Mth.floor(x + radius));
            minZ = Math.min(minZ, Mth.floor(z - radius) - 1);
            maxZ = Math.max(maxZ, Mth.floor(z + radius));
        }
        for (int branch = walk + 1; branch < this.walks; branch = this.walkInts[branch * WALK_INTS + 1]) {
            minX = Math.min(minX, this.walkInts[branch * WALK_INTS + 4]);
            maxX = Math.max(maxX, this.walkInts[branch * WALK_INTS + 5]);
            minZ = Math.min(minZ, this.walkInts[branch * WALK_INTS + 6]);
            maxZ = Math.max(maxZ, this.walkInts[branch * WALK_INTS + 7]);
        }
        this.walkInts[at + 4] = minX;
        this.walkInts[at + 5] = maxX;
        this.walkInts[at + 6] = minZ;
        this.walkInts[at + 7] = maxZ;
    }

    // how wide a step is before it is multiplied, one for rooms, which have theirs as the multiplier
    private double radius(final int walk, final int step) {
        final int length = this.walkInts[walk * WALK_INTS + 2];
        return length == 0 ? 1.0 : 1.5 + Mth.sin(Mth.PI * this.numbers[step] / length) * (float) this.walkDoubles[walk * WALK_DOUBLES];
    }

    /**
     * Carves what reaches a chunk
     *
     * @param seed
     *     the seed of the world
     * @param chunk
     *     the chunk
     * @param output
     *     where it is carved
     */
    public void carve(final long seed, final ChunkPos chunk, final CarverOutput output) {
        final int x = chunk.getMinBlockX();
        final int z = chunk.getMinBlockZ();
        if (this.minX <= x + 15 && this.maxX >= x && this.minZ <= z + 15 && this.maxZ >= z) {
            for (int walk = 0; walk < this.walks; ) {
                final int at = walk * WALK_INTS;
                final boolean reaches = this.walkInts[at + 4] <= x + 15 && this.walkInts[at + 5] >= x && this.walkInts[at + 6] <= z + 15 && this.walkInts[at + 7] >= z;
                walk = reaches && this.walk(walk, chunk, output) ? walk + 1 : this.walkInts[at + 1];
            }
        }
        if (this.others.length == 0) {
            return;
        }

        final ChunkPos source = new ChunkPos(this.chunkX, this.chunkZ);
        final WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(RandomSupport.generateUniqueSeed()));
        for (int i = 0; i < this.others.length; i++) {
            random.setLargeFeatureSeed(seed + this.otherSeeds[i], this.chunkX, this.chunkZ);
            this.others[i].isStartChunk(random);
            this.others[i].carve(this.context, random, chunk, source, output);
        }
    }

    // false if it gets too far away to go on, and then nothing branches off of it either
    private boolean walk(final int walk, final ChunkPos chunk, final CarverOutput output) {
        final int from = this.walkInts[walk * WALK_INTS];
        final int to = from + this.walkInts[walk * WALK_INTS + 3];
        final int length = this.walkInts[walk * WALK_INTS + 2];
        final float thickness = (float) this.walkDoubles[walk * WALK_DOUBLES];
        final double verticalScale = this.walkDoubles[walk * WALK_DOUBLES + 1];
        final double horizontalMultiplier = this.walkDoubles[walk * WALK_DOUBLES + 2];
        final double verticalMultiplier = this.walkDoubles[walk * WALK_DOUBLES + 3];
        final double floor = this.floors[walk];
        for (int step = from; step < to; step++) {
            final double x = this.positions[step * 3];
            final double y = this.positions[step * 3 + 1];
            final double z = this.positions[step * 3 + 2];
            if (length == 0) {
                carve(chunk, x, y, z, horizontalMultiplier, verticalMultiplier, floor, output);
                continue;
            }

            if (!WorldCarver.canReach(chunk, x, z, this.numbers[step], length, thickness)) {
                return false;
            }
            final double horizontalRadius = this.radius(walk, step);
            final double verticalRadius = horizontalRadius * verticalScale;
            carve(chunk, x, y, z, horizontalRadius * horizontalMultiplier, verticalRadius * verticalMultiplier, floor, output);
        }
        return true;
    }

    // the same blocks as WorldCarver.carveEllipsoid, which are without a gap in each column, so that only their ends are looked for
    private static void carve(
        final ChunkPos chunk, final double x, final double y, final double z, final double horizontalRadius, final double verticalRadius, final double floor, final CarverOutput output
    ) {
        if (!(output instanceof final CarvingMask mask) || !(horizontalRadius > 0.0) || !(verticalRadius > 0.0)) {
            WorldCarver.carveEllipsoid(
                chunk, x, y, z, horizontalRadius, verticalRadius, output, (xd, yd, zd, worldY) -> CaveWorldCarver.canvas$shouldSkip(xd, yd, zd, floor)
            );
            return;
        }

        final double maxDelta = 16.0 + horizontalRadius * 2.0;
        if (Math.abs(x - chunk.getMiddleBlockX()) > maxDelta || Math.abs(z - chunk.getMiddleBlockZ()) > maxDelta) {
            return;
        }
        final int chunkMinX = chunk.getMinBlockX();
        final int chunkMinZ = chunk.getMinBlockZ();
        final int minX = Math.max(Mth.floor(x - horizontalRadius) - chunkMinX - 1, 0);
        final int maxX = Math.min(Mth.floor(x + horizontalRadius) - chunkMinX, 15);
        final int minZ = Math.max(Mth.floor(z - horizontalRadius) - chunkMinZ - 1, 0);
        final int maxZ = Math.min(Mth.floor(z + horizontalRadius) - chunkMinZ, 15);
        final int minY = Math.max(Mth.floor(y - verticalRadius) - 1, mask.minY()) + 1;
        final int maxY = Math.min(Mth.floor(y + verticalRadius) + 1, mask.maxY());
        for (int blockX = minX; blockX <= maxX; blockX++) {
            final double xd = (chunkMinX + blockX + 0.5 - x) / horizontalRadius;
            for (int blockZ = minZ; blockZ <= maxZ; blockZ++) {
                final double zd = (chunkMinZ + blockZ + 0.5 - z) / horizontalRadius;
                final double apart = xd * xd + zd * zd;
                if (apart >= 1.0) {
                    continue;
                }

                // rounding may put these one off
                final double half = Math.sqrt(1.0 - apart) * verticalRadius;
                int top = Math.min(Mth.floor(y + 0.5 + half), maxY);
                while (top < maxY && carves(xd, zd, top + 1, y, verticalRadius, floor)) {
                    top++;
                }
                while (top >= minY && !carves(xd, zd, top, y, verticalRadius, floor)) {
                    top--;
                }
                int bottom = Math.clamp(Mth.ceil(y + 0.5 + Math.max(-half, floor * verticalRadius)), minY, Math.max(minY, top));
                while (bottom > minY && carves(xd, zd, bottom - 1, y, verticalRadius, floor)) {
                    bottom--;
                }
                while (bottom <= top && !carves(xd, zd, bottom, y, verticalRadius, floor)) {
                    bottom++;
                }
                if (bottom <= top) {
                    mask.canvas$carve(blockX, bottom, top, blockZ);
                }
            }
        }
    }

    private static boolean carves(final double xd, final double zd, final int blockY, final double y, final double verticalRadius, final double floor) {
        return !CaveWorldCarver.canvas$shouldSkip(xd, (blockY - 0.5 - y) / verticalRadius, zd, floor);
    }

    @Override
    public int minY() {
        throw new UnsupportedOperationException();
    }

    @Override
    public int maxY() {
        throw new UnsupportedOperationException();
    }

    @Override
    public void carve(final int x, final int y, final int z) {
        throw new UnsupportedOperationException();
    }
}
