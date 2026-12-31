package io.canvasmc.canvas.world.entities;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.FluidState;
import org.bukkit.support.environment.Normal;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Checks that the fluids in some blocks are told in the order and the way the blocks tell them themselves.
 */
@Normal
public class TouchedFluidsTest {

    private static final int SIDE = 6;

    @RepeatedTest(10)
    public void tellsWhatTheBlocksTell(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        final Blockspace level = new Blockspace();
        for (int round = 0; round < 300; ++round) {
            for (final BlockPos pos : BlockPos.betweenClosed(-1, -1, -1, SIDE + 1, SIDE + 1, SIDE + 1)) {
                level.states.put(pos.immutable(), pick(random));
            }

            final int minX = random.nextInt(SIDE);
            final int minY = random.nextInt(SIDE);
            final int minZ = random.nextInt(SIDE);
            final int maxX = random.nextInt(minX, SIDE);
            final int maxY = random.nextInt(minY, SIDE);
            final int maxZ = random.nextInt(minZ, SIDE);
            final TouchedFluids fluids = new TouchedFluids(level, minX, minY, minZ, maxX, maxY, maxZ);
            for (int look = 0; look < 2; ++look) {
                int index = 0;
                for (int x = minX; x <= maxX; ++x) {
                    for (int y = minY; y <= maxY; ++y) {
                        for (int z = minZ; z <= maxZ; ++z) {
                            final BlockPos pos = new BlockPos(x, y, z);
                            final FluidState state = level.getFluidState(pos);
                            if (state.isEmpty()) {
                                continue;
                            }

                            assertEquals(pos, fluids.position(index));
                            assertEquals(state, fluids.state(index));
                            assertEquals(state.getHeight(level, pos), fluids.height(index));
                            assertEquals(state.getHeightForCamera(level, pos), fluids.heightForCamera(level, index));
                            assertEquals(state.getFlow(level, pos), fluids.flow(level, index));
                            ++index;
                        }
                    }
                }
                assertEquals(index, fluids.size());
            }
        }
    }

    private static BlockState pick(final Random random) {
        return switch (random.nextInt(7)) {
            case 0, 1 -> Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, random.nextInt(16));
            case 2 -> Blocks.LAVA.defaultBlockState().setValue(LiquidBlock.LEVEL, random.nextInt(16));
            case 3 -> Blocks.OAK_STAIRS.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, random.nextBoolean());
            case 4 -> Blocks.STONE.defaultBlockState();
            default -> Blocks.AIR.defaultBlockState();
        };
    }

    private static final class Blockspace implements BlockGetter {
        private final Map<BlockPos, BlockState> states = new HashMap<>();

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
            return this.getFluidState(pos);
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
            return -64;
        }
    }
}
