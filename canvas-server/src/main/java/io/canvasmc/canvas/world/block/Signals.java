package io.canvasmc.canvas.world.block;

import io.papermc.paper.threadedregions.RegionizedWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RedstoneWireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.redstone.Redstone;

/**
 * Reads redstone signals from a table each block state carries, as the signal of nearly every state depends on nothing
 * but the state and the direction. Blocks are only asked where their signal depends on more, such as a comparator's.
 */
public final class Signals {
    private static final Direction[] DIRECTIONS = Direction.values();
    private static final int[] STEP_X = new int[6];
    private static final int[] STEP_Y = new int[6];
    private static final int[] STEP_Z = new int[6];

    // four bits for the signal in each direction, four for the direct signal in each, then one for each that has to be asked
    private static final int DIRECT = 24;
    private static final int ASK = 48;
    private static final int ASK_DIRECT = 54;
    private static final long CONDUCTS = 1L << 60;
    private static final long ASK_CONDUCTS = 1L << 61;
    private static final long KNOWN = 1L << 62;
    private static final long ANY_DIRECT = 0xFFFFFFL << DIRECT | 0x3FL << ASK_DIRECT;
    private static final int EDGE = 29_999_900;

    static {
        for (final Direction direction : DIRECTIONS) {
            STEP_X[direction.ordinal()] = direction.getStepX();
            STEP_Y[direction.ordinal()] = direction.getStepY();
            STEP_Z[direction.ordinal()] = direction.getStepZ();
        }
    }

    private Signals() {
    }

    /** Whether signals around here can be read from the tables: not while a growing tree is captured, nor at the edge of the world. */
    public static boolean usable(final ServerLevel level, final BlockPos pos) {
        final RegionizedWorldData data = level.getCurrentWorldData();
        return data != null && !data.captureTreeGeneration
            && pos.getX() > -EDGE && pos.getX() < EDGE && pos.getZ() > -EDGE && pos.getZ() < EDGE;
    }

    public static LevelChunk chunk(final ServerLevel level, final int x, final int z) {
        return (LevelChunk) level.getChunk(x >> 4, z >> 4, ChunkStatus.FULL, true);
    }

    public static boolean anyNeighbor(final ServerLevel level, final BlockPos pos) {
        final int x = pos.getX();
        final int y = pos.getY();
        final int z = pos.getZ();
        final LevelChunk chunk = chunk(level, x, z);
        for (int direction = 0; direction < 6; direction++) {
            if (any(level, chunk, x + STEP_X[direction], y + STEP_Y[direction], z + STEP_Z[direction], direction)) {
                return true;
            }
        }
        return false;
    }

    public static int bestNeighbor(final ServerLevel level, final BlockPos pos) {
        final int x = pos.getX();
        final int y = pos.getY();
        final int z = pos.getZ();
        final LevelChunk chunk = chunk(level, x, z);
        int best = Redstone.SIGNAL_MIN;
        for (int direction = 0; direction < 6 && best < Redstone.SIGNAL_MAX; direction++) {
            best = Math.max(best, signal(level, chunk, x + STEP_X[direction], y + STEP_Y[direction], z + STEP_Z[direction], direction));
        }
        return best;
    }

    /** Whether a piston is powered: by what is around it except on the side it pushes to, or by what would power the block above it. */
    public static boolean reachesPiston(final ServerLevel level, final BlockPos pos, final Direction pushes) {
        final int x = pos.getX();
        final int y = pos.getY();
        final int z = pos.getZ();
        final LevelChunk chunk = chunk(level, x, z);
        for (int direction = 0; direction < 6; direction++) {
            if (direction != pushes.ordinal() && any(level, chunk, x + STEP_X[direction], y + STEP_Y[direction], z + STEP_Z[direction], direction)) {
                return true;
            }
        }
        if (any(level, chunk, x, y, z, Direction.DOWN.ordinal())) {
            return true;
        }
        for (int direction = Direction.UP.ordinal(); direction < 6; direction++) {
            if (any(level, chunk, x + STEP_X[direction], y + 1 + STEP_Y[direction], z + STEP_Z[direction], direction)) {
                return true;
            }
        }
        return false;
    }

    public static boolean any(final ServerLevel level, final LevelChunk near, final int x, final int y, final int z, final int direction) {
        final BlockState state = state(level, near, x, y, z);
        final long table = table(state);
        return own(state, table, level, x, y, z, direction) > 0 || conducts(state, table, level, x, y, z) && directTo(level, near, x, y, z) > 0;
    }

    public static int signal(final ServerLevel level, final LevelChunk near, final int x, final int y, final int z, final int direction) {
        final BlockState state = state(level, near, x, y, z);
        final long table = table(state);
        final int signal = own(state, table, level, x, y, z, direction);
        return conducts(state, table, level, x, y, z) ? Math.max(signal, directTo(level, near, x, y, z)) : signal;
    }

    /** The strongest signal that the blocks around a conductor put into it. */
    public static int directTo(final ServerLevel level, final LevelChunk near, final int x, final int y, final int z) {
        int best = Redstone.SIGNAL_MIN;
        for (int direction = 0; direction < 6 && best < Redstone.SIGNAL_MAX; direction++) {
            final int fromX = x + STEP_X[direction];
            final int fromY = y + STEP_Y[direction];
            final int fromZ = z + STEP_Z[direction];
            final BlockState state = state(level, near, fromX, fromY, fromZ);
            final long table = table(state);
            if ((table & ANY_DIRECT) == 0) {
                continue;
            }
            best = Math.max(best, (table >>> ASK_DIRECT + direction & 1) == 0
                ? (int) (table >>> DIRECT + direction * 4) & 15
                : state.getBlock() instanceof final RedstoneWireBlock wire
                ? wire(wire, state, level, fromX, fromY, fromZ, direction)
                : state.getDirectSignal(level, new BlockPos(fromX, fromY, fromZ), DIRECTIONS[direction]));
        }
        return best;
    }

    /** Tells the comparators that read a changed block, beside it or behind a conductor, as Level does, with one look at the region's borders. */
    public static void tellComparators(final ServerLevel level, final BlockPos pos, final Block changed) {
        final LevelChunk near = chunk(level, pos.getX(), pos.getZ());
        for (final Direction direction : Direction.Plane.HORIZONTAL) {
            int x = pos.getX() + direction.getStepX();
            final int y = pos.getY();
            int z = pos.getZ() + direction.getStepZ();
            final LevelChunk chunk = near.locX == x >> 4 && near.locZ == z >> 4 ? near : level.getChunkIfLoaded(x >> 4, z >> 4);
            if (chunk == null) {
                continue;
            }
            BlockState state = chunk.getBlockStateFinal(x, y, z);
            if (!state.is(Blocks.COMPARATOR)) {
                if (!conducts(state, table(state), level, x, y, z)) {
                    continue;
                }
                x += direction.getStepX();
                z += direction.getStepZ();
                state = state(level, chunk, x, y, z);
            }
            if (state.is(Blocks.COMPARATOR)) {
                level.neighborChanged(state, new BlockPos(x, y, z), changed, null, false);
            }
        }
    }

    /** What a state signals, for the methods below: the same as long as the state is. */
    public static long of(final BlockState state) {
        return table(state);
    }

    public static boolean asksConductor(final long table) {
        return (table & ASK_CONDUCTS) != 0;
    }

    public static boolean conducts(final BlockState state, final long table, final ServerLevel level, final BlockPos pos) {
        return (table & ASK_CONDUCTS) == 0 ? (table & CONDUCTS) != 0 : state.isRedstoneConductor(level, pos);
    }

    public static int own(final BlockState state, final long table, final ServerLevel level, final BlockPos pos, final Direction direction) {
        return (table >>> ASK + direction.ordinal() & 1) == 0
            ? (int) (table >>> direction.ordinal() * 4) & 15
            : state.getSignal(level, pos, direction);
    }

    public static int direct(final BlockState state, final long table, final ServerLevel level, final BlockPos pos, final Direction direction) {
        return (table >>> ASK_DIRECT + direction.ordinal() & 1) == 0
            ? (int) (table >>> DIRECT + direction.ordinal() * 4) & 15
            : state.getDirectSignal(level, pos, direction);
    }

    private static int own(final BlockState state, final long table, final ServerLevel level, final int x, final int y, final int z, final int direction) {
        return (table >>> ASK + direction & 1) == 0
            ? (int) (table >>> direction * 4) & 15
            : state.getBlock() instanceof final RedstoneWireBlock wire
            ? wire(wire, state, level, x, y, z, direction)
            : state.getSignal(level, new BlockPos(x, y, z), DIRECTIONS[direction]);
    }

    /** Both signals of a live wire, as it gives them itself. */
    private static int wire(final RedstoneWireBlock wire, final BlockState state, final ServerLevel level, final int x, final int y, final int z, final int direction) {
        final Direction from = DIRECTIONS[direction];
        if (from == Direction.DOWN || !level.getCurrentWorldData().shouldSignal) {
            return Redstone.SIGNAL_MIN;
        }
        return from == Direction.UP || wire.canvas$connects(level, state, new BlockPos(x, y, z), from.getOpposite())
            ? state.getValue(RedstoneWireBlock.POWER)
            : Redstone.SIGNAL_MIN;
    }

    private static boolean conducts(final BlockState state, final long table, final ServerLevel level, final int x, final int y, final int z) {
        return (table & ASK_CONDUCTS) == 0 ? (table & CONDUCTS) != 0 : state.isRedstoneConductor(level, new BlockPos(x, y, z));
    }

    private static BlockState state(final ServerLevel level, final LevelChunk near, final int x, final int y, final int z) {
        final LevelChunk chunk = near.locX == x >> 4 && near.locZ == z >> 4 ? near : chunk(level, x, z);
        return chunk.getBlockStateFinal(x, y, z);
    }

    private static long table(final BlockState state) {
        final long table = state.canvas$signals;
        return table != 0 ? table : (state.canvas$signals = compile(state));
    }

    // asks with neither a level nor a position: an answer that comes back anyway can't depend on them
    private static long compile(final BlockState state) {
        final boolean live = state.getBlock() instanceof RedstoneWireBlock && state.getValue(RedstoneWireBlock.POWER) > 0;
        long table = KNOWN;
        for (final Direction direction : DIRECTIONS) {
            table |= entry(state, direction, live, false) | entry(state, direction, live, true);
        }
        try {
            return state.isRedstoneConductor(null, null) ? table | CONDUCTS : table;
        } catch (final NullPointerException needsLevel) {
            return table | ASK_CONDUCTS;
        }
    }

    // a wire's signal also depends on whether the region is asking for it, so a live one is always asked
    private static long entry(final BlockState state, final Direction direction, final boolean live, final boolean direct) {
        final long ask = 1L << (direct ? ASK_DIRECT : ASK) + direction.ordinal();
        if (live) {
            return ask;
        }
        try {
            final int signal = direct ? state.getDirectSignal(null, null, direction) : state.getSignal(null, null, direction);
            return (signal & ~15) == 0 ? (long) signal << (direct ? DIRECT : 0) + direction.ordinal() * 4 : ask;
        } catch (final NullPointerException needsLevel) {
            return ask;
        }
    }
}
