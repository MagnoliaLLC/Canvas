package io.canvasmc.canvas.world.block;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Tells the blocks that do something to what stands on them, like sculk sensors and turtle eggs do, from all others.
 */
public final class StepEffects {
    private static final ClassValue<Boolean> OF_CLASS = new ClassValue<>() {
        @Override
        protected Boolean computeValue(final Class<?> type) {
            try {
                return type.getMethod("stepOn", Level.class, BlockPos.class, BlockState.class, Entity.class).getDeclaringClass() != Block.class;
            } catch (final NoSuchMethodException exception) {
                throw new IllegalStateException("No block to step on: " + type, exception);
            }
        }
    };

    private StepEffects() {
    }

    /**
     * Gets if the block may do something when stepped on
     *
     * @param block
     *     the block
     *
     * @return {@code true} if it may, {@code false} if it never does
     */
    public static boolean mayHave(final Block block) {
        return OF_CLASS.get(block.getClass());
    }
}
