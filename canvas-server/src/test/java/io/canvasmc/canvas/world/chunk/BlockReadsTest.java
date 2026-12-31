package io.canvasmc.canvas.world.chunk;

import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;

import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Checks that a block is read as it was last written, whatever the section stores its blocks as and wherever it came from.
 */
@Normal
public class BlockReadsTest {
    private static final Strategy<BlockState> STRATEGY = Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY);

    @RepeatedTest(14)
    public void readsWhatWasWritten(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        final List<BlockState> states = new ArrayList<>();
        Block.BLOCK_STATE_REGISTRY.forEach(states::add);
        final int kinds = 1 << repetition.getCurrentRepetition() - 1;
        final BlockState[] written = new BlockState[16 * 16 * 16];
        Arrays.fill(written, Blocks.AIR.defaultBlockState());
        final PalettedContainer<BlockState> blocks = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), STRATEGY);
        checkAll(written, blocks);

        for (int step = 0; step < 12_000; ++step) {
            final int index = random.nextInt(written.length);
            final BlockState state = states.get(random.nextInt(kinds) * 31 % states.size());
            assertSame(written[index], blocks.getAndSet(index & 15, index >> 8, index >> 4 & 15, state));
            written[index] = state;
            final int other = random.nextInt(written.length);
            assertSame(written[other], blocks.get(other));
            assertSame(written[other], blocks.get(other & 15, other >> 8, other >> 4 & 15));
        }
        checkAll(written, blocks);
        checkAll(written, blocks.copy());
        checkAll(written, PalettedContainer.unpack(STRATEGY, blocks.pack(STRATEGY), Blocks.AIR.defaultBlockState(), null).getOrThrow());

        final FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        blocks.write(buffer);
        final PalettedContainer<BlockState> read = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), STRATEGY);
        read.read(buffer);
        checkAll(written, read);
    }

    private static void checkAll(final BlockState[] written, final PalettedContainer<BlockState> blocks) {
        for (int index = 0; index < written.length; ++index) {
            assertSame(written[index], blocks.get(index));
        }
    }
}
