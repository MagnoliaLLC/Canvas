package io.canvasmc.canvas.world.block;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.pathfinder.AmphibiousNodeEvaluator;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.PathTypeCache;
import net.minecraft.world.level.pathfinder.PathfindingContext;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import org.bukkit.support.environment.Normal;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Checks that what the path type cache remembers of a place, for walking and for amphibious mobs, is what the blocks
 * there say after any change, as long as the changed position was invalidated.
 */
@Normal
public class PathTypeCacheTest {

    private static final int SIDE = 10;
    private static final int HEIGHT = 6;

    @RepeatedTest(4)
    public void remembersWhatTheBlocksSay(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        final List<BlockState> states = new ArrayList<>();
        for (final Block block : BuiltInRegistries.BLOCK) {
            states.addAll(block.getStateDefinition().getPossibleStates());
        }
        final Blockspace level = new Blockspace();
        for (final BlockPos pos : BlockPos.betweenClosed(0, 0, 0, SIDE, HEIGHT, SIDE)) {
            level.states.put(pos.immutable(), pick(states, random));
        }
        level.states.remove(new BlockPos(3, 2, 3)); // not loaded

        final PathTypeCache cache = new PathTypeCache();
        final ServerLevel serverLevel = mock(ServerLevel.class);
        when(serverLevel.getPathTypeCache()).thenReturn(cache);
        final PathfindingContext cached = context(level, serverLevel);
        final PathfindingContext plain = context(level, mock(Level.class));
        final WalkNodeEvaluator walking = new WalkNodeEvaluator();
        final WalkNodeEvaluator amphibious = new AmphibiousNodeEvaluator(false);

        for (int round = 0; round < 300; ++round) {
            for (int look = 0; look < 200; ++look) {
                final int x = random.nextInt(SIDE + 1);
                final int y = random.nextInt(HEIGHT + 1);
                final int z = random.nextInt(SIDE + 1);
                assertEquals(walking.getPathType(plain, x, y, z), walking.getPathType(cached, x, y, z));
                final PathType expected = vanillaAmphibious(plain, walking, x, y, z);
                assertEquals(expected, amphibious.getPathType(plain, x, y, z));
                assertEquals(expected, amphibious.getPathType(cached, x, y, z));
            }
            final BlockPos changed = new BlockPos(random.nextInt(SIDE + 1), random.nextInt(HEIGHT + 1), random.nextInt(SIDE + 1));
            level.states.put(changed, pick(states, random));
            cache.invalidate(changed);
        }
    }

    private static PathType vanillaAmphibious(final PathfindingContext context, final WalkNodeEvaluator walking, final int x, final int y, final int z) {
        if (context.getPathTypeFromState(x, y, z) != PathType.WATER) {
            return walking.getPathType(context, x, y, z);
        }
        for (final Direction direction : Direction.values()) {
            if (context.getPathTypeFromState(x + direction.getStepX(), y + direction.getStepY(), z + direction.getStepZ()) == PathType.BLOCKED) {
                return PathType.WATER_BORDER;
            }
        }
        return PathType.WATER;
    }

    private static BlockState pick(final List<BlockState> states, final Random random) {
        return switch (random.nextInt(5)) {
            case 0, 1 -> Blocks.WATER.defaultBlockState();
            case 2 -> Blocks.AIR.defaultBlockState();
            default -> states.get(random.nextInt(states.size()));
        };
    }

    private static PathfindingContext context(final CollisionGetter blocks, final Level level) {
        final Mob mob = mock(Mob.class);
        when(mob.level()).thenReturn(level);
        when(mob.blockPosition()).thenReturn(BlockPos.ZERO);
        return new PathfindingContext(blocks, mob);
    }

    private static final class Blockspace implements CollisionGetter {
        private final Map<BlockPos, BlockState> states = new HashMap<>();

        @Override
        public WorldBorder getWorldBorder() {
            throw new UnsupportedOperationException();
        }

        @Override
        public BlockGetter getChunkForCollisions(final int chunkX, final int chunkZ) {
            return this;
        }

        @Override
        public List<net.minecraft.world.phys.shapes.VoxelShape> getEntityCollisions(final net.minecraft.world.entity.@Nullable Entity source, final net.minecraft.world.phys.AABB testArea) {
            return List.of();
        }

        @Override
        public @Nullable BlockEntity getBlockEntity(final BlockPos pos) {
            return null;
        }

        @Override
        public BlockState getBlockState(final BlockPos pos) {
            return this.states.getOrDefault(pos, Blocks.AIR.defaultBlockState());
        }

        @Override
        public @Nullable BlockState getBlockStateIfLoaded(final BlockPos pos) {
            return this.states.get(pos);
        }

        @Override
        public @Nullable FluidState getFluidIfLoaded(final BlockPos pos) {
            final BlockState state = this.states.get(pos);
            return state == null ? null : state.getFluidState();
        }

        @Override
        public FluidState getFluidState(final BlockPos pos) {
            return this.getBlockState(pos).getFluidState();
        }

        @Override
        public int getHeight() {
            return 384;
        }

        @Override
        public int getMinY() {
            return 0;
        }
    }
}
