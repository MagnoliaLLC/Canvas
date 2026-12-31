package io.canvasmc.canvas.world.chunk;

import java.util.List;
import java.util.Random;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that space only counts as open where a look at every block finds nothing that could matter, across chunks and
 * sections too.
 */
@Normal
public class OpenSpaceTest {
    private static final int OFTEN = 40;
    private static final int LOWEST_SECTION = -1;
    private static final List<BlockState> SOME = List.of(
        Blocks.STONE.defaultBlockState(), Blocks.WATER.defaultBlockState(), Blocks.OAK_FENCE.defaultBlockState(), Blocks.OAK_SLAB.defaultBlockState(),
        Blocks.SHORT_GRASS.defaultBlockState(), Blocks.COBWEB.defaultBlockState(), Blocks.MOVING_PISTON.defaultBlockState(), Blocks.SHULKER_BOX.defaultBlockState()
    );

    private final LevelChunkSection[][] chunks = new LevelChunkSection[4][2];
    private final Level level = Mockito.mock(Level.class);

    @BeforeAll
    public static void tellWhatBlocksDo() {
        BlockBehaviour.BlockStateBase.canvas$initPathTypeCache();
    }

    private void build(final Random random, final int blocks) {
        for (int index = 0; index < this.chunks.length; ++index) {
            for (int section = 0; section < 2; ++section) {
                final PalettedContainer<BlockState> states = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
                for (int count = random.nextInt(blocks + 1); count > 0; --count) {
                    states.getAndSet(random.nextInt(16), random.nextInt(16), random.nextInt(16), SOME.get(random.nextInt(SOME.size())));
                }
                this.chunks[index][section] = new LevelChunkSection(states, null);
                for (int move = 0; move < OFTEN; ++move) {
                    this.chunks[index][section].canvas$shapesForMove();
                }
            }
            final ChunkAccess chunk = Mockito.mock(ChunkAccess.class);
            Mockito.when(chunk.getSections()).thenReturn(this.chunks[index]);
            Mockito.when(chunk.getMinSectionY()).thenReturn(LOWEST_SECTION);
            Mockito.when(this.level.getChunk((index & 1) - 1, (index >> 1) - 1, ChunkStatus.FULL, false)).thenReturn(chunk);
        }
    }

    private BlockState at(final int x, final int y, final int z) {
        final int section = (y >> 4) - LOWEST_SECTION;
        return section < 0 || section > 1
            ? Blocks.AIR.defaultBlockState()
            : this.chunks[(x >> 4) + 1 | (z >> 4) + 1 << 1][section].getBlockState(x & 15, y & 15, z & 15);
    }

    @RepeatedTest(12)
    public void isOnlyOpenWhereNothingMatters(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        this.build(random, 1 << repetition.getCurrentRepetition());
        for (int step = 0; step < 4000; ++step) {
            final int minX = random.nextInt(-14, 11);
            final int minY = random.nextInt(-20, 18);
            final int minZ = random.nextInt(-14, 11);
            final int maxX = minX + random.nextInt(4);
            final int maxY = minY + random.nextInt(4);
            final int maxZ = minZ + random.nextInt(4);
            boolean filled = false;
            boolean affected = false;
            boolean hindered = false;
            boolean mayReachIn = false;
            for (int x = minX - 1; x <= maxX + 1; ++x) {
                for (int y = minY - 1; y <= maxY + 1; ++y) {
                    for (int z = minZ - 1; z <= maxZ + 1; ++z) {
                        final BlockState state = this.at(x, y, z);
                        final boolean solid = !state.moonrise$emptyContextCollisionShape() && !state.is(Blocks.WATER);
                        if (x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ) {
                            filled |= !state.isAir();
                            affected |= solid || !state.canvas$noInsideEffect;
                            hindered |= solid;
                        }
                        hindered |= state.hasLargeCollisionShape() || state.is(Blocks.MOVING_PISTON);
                        mayReachIn |= state.canvas$shape() == SectionShapes.OTHER;
                    }
                }
            }

            final int found = OpenSpace.look(this.level, minX, minY, minZ, maxX, maxY, maxZ);
            final boolean unaffected = (found & OpenSpace.UNAFFECTED) != 0;
            final boolean unhindered = (found & OpenSpace.UNHINDERED) != 0;
            final boolean empty = (found & OpenSpace.EMPTY) != 0;
            assertEquals(!affected, unaffected);
            assertEquals(!filled, empty);
            assertFalse(hindered && unhindered);
            assertTrue(hindered || mayReachIn || unhindered);
        }
    }

    @Test
    public void isNotOpenNextToAChunkThatIsNotLoaded() {
        this.build(new Random(1L), 0);
        assertEquals(OpenSpace.UNAFFECTED | OpenSpace.UNHINDERED | OpenSpace.EMPTY, OpenSpace.look(this.level, -15, 0, -15, 14, 3, 14));
        assertEquals(OpenSpace.NONE, OpenSpace.look(this.level, -16, 0, -15, 14, 3, 14));
    }
}
