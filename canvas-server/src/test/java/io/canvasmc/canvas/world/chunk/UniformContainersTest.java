package io.canvasmc.canvas.world.chunk;

import io.netty.buffer.Unpooled;
import java.util.Arrays;
import java.util.Random;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Checks that containers which share what they hold never see each other's changes.
 */
@Normal
public class UniformContainersTest {
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final BlockState STONE = Blocks.STONE.defaultBlockState();
    private static final BlockState GRASS = Blocks.GRASS_BLOCK.defaultBlockState();

    private final Strategy<BlockState> strategy = Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY);

    private PalettedContainer<BlockState> filledWith(final BlockState state) {
        return new PalettedContainer<>(state, this.strategy, null);
    }

    private static void assertOnly(final BlockState state, final PalettedContainer<BlockState> blocks) {
        for (int index = 0; index < 4096; ++index) {
            assertSame(state, blocks.get(index));
        }
        assertEquals(0, blocks.bitsPerEntry());
    }

    @Test
    public void sharesUntilItChanges() {
        final PalettedContainer<BlockState> changed = this.filledWith(AIR);
        final PalettedContainer<BlockState> other = this.filledWith(AIR);
        final PalettedContainer<BlockState> copy = changed.copy();
        assertSame(changed.data, other.data);
        assertSame(changed.data, copy.data);
        assertNotSame(changed.data, this.filledWith(STONE).data);

        final Random random = new Random(1);
        final BlockState[] expected = new BlockState[4096];
        Arrays.fill(expected, AIR);
        for (int change = 0; change < 6000; ++change) {
            final int index = random.nextInt(4096);
            final BlockState state = Block.BLOCK_STATE_REGISTRY.byId(random.nextInt(change < 3000 ? 12 : 3000));
            assertSame(expected[index], changed.getAndSet(index & 15, index >> 8, index >> 4 & 15, state));
            expected[index] = state;
        }
        for (int index = 0; index < 4096; ++index) {
            assertSame(expected[index], changed.get(index));
        }
        assertOnly(AIR, other);
        assertOnly(AIR, copy);
        assertOnly(AIR, this.filledWith(AIR));
    }

    @Test
    public void readsWithoutTouchingWhatOthersShare() {
        final FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        this.filledWith(STONE).write(buffer, null, 0);

        final PalettedContainer<BlockState> reading = this.filledWith(AIR);
        final PalettedContainer<BlockState> other = this.filledWith(AIR);
        reading.read(buffer);
        assertOnly(STONE, reading);
        assertOnly(AIR, other);
    }

    @Test
    public void growsWithThePresetsOfItsOwn() {
        final PalettedContainer<BlockState> preset = new PalettedContainer<>(AIR, this.strategy, new BlockState[]{GRASS, STONE});
        final PalettedContainer<BlockState> other = this.filledWith(AIR);
        assertSame(preset.data, other.data);
        preset.set(5, GRASS);
        assertSame(GRASS, preset.get(5));
        assertSame(AIR, preset.get(6));
        assertOnly(AIR, other);
    }
}
