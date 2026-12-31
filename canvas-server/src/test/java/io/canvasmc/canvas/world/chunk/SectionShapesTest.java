package io.canvasmc.canvas.world.chunk;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.MovingPistonBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.phys.shapes.Shapes;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that the shapes of a section are always those of its blocks, and that a shape is only told of blocks it is true for.
 */
@Normal
public class SectionShapesTest {
    private static final int OFTEN = 1000;

    @Test
    public void tellsNoBlockAnotherShape() {
        int cubes = 0;
        for (final BlockState state : Block.BLOCK_STATE_REGISTRY) {
            switch (state.canvas$shape()) {
                case SectionShapes.EMPTY -> assertTrue(state.moonrise$emptyContextCollisionShape(), state::toString);
                case SectionShapes.FLUID -> assertTrue(state.moonrise$getConstantContextCollisionShape() == null && state.canvas$isFluidPassedBy(null), state::toString);
                case SectionShapes.CUBE -> {
                    ++cubes;
                    assertSame(Shapes.block(), state.moonrise$getConstantContextCollisionShape(), state::toString);
                    assertFalse(state.hasLargeCollisionShape(), state::toString);
                    assertFalse(state.getBlock() instanceof MovingPistonBlock, state::toString);
                }
                default -> assertFalse(state.moonrise$emptyContextCollisionShape(), state::toString);
            }
        }
        assertTrue(cubes > 0);
        assertEquals(SectionShapes.CUBE, Blocks.STONE.defaultBlockState().canvas$shape());
        assertEquals(SectionShapes.FLUID, Blocks.WATER.defaultBlockState().canvas$shape());
        assertEquals(SectionShapes.EMPTY, Blocks.AIR.defaultBlockState().canvas$shape());
        assertEquals(SectionShapes.OTHER, Blocks.OAK_FENCE.defaultBlockState().canvas$shape());
    }

    @RepeatedTest(8)
    public void followsEveryChange(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        final List<BlockState> states = new ArrayList<>();
        Block.BLOCK_STATE_REGISTRY.forEach(states::add);
        final int kinds = 1 << repetition.getCurrentRepetition();
        final PalettedContainer<BlockState> blocks = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
        SectionShapes shapes = SectionShapes.onMove(null, blocks, OFTEN);
        assertNotNull(shapes);

        for (int step = 0; step < 3000; ++step) {
            final int x = random.nextInt(16);
            final int y = random.nextInt(16);
            final int z = random.nextInt(16);
            final BlockState state = states.get(random.nextInt(kinds) * 97 % states.size());
            blocks.getAndSet(x, y, z, state);
            if (random.nextInt(50) == 0) {
                // written without the section knowing
                assertNull(SectionShapes.onMove(shapes, blocks, 0));
                final SectionShapes again = SectionShapes.onMove(shapes, blocks, OFTEN);
                assertNotSame(shapes, again);
                shapes = again;
            } else {
                shapes.set(x, y, z, state);
                assertSame(shapes, SectionShapes.onMove(shapes, blocks, 0));
            }

            final int minX = random.nextInt(16);
            final int maxX = random.nextInt(minX, 16);
            final int row = shapes.row(y, z, minX, maxX);
            final int unknown = SectionShapes.unknownRow(minX, maxX);
            for (int at = 0; at < 16; ++at) {
                final boolean wanted = at >= minX && at <= maxX;
                assertEquals(wanted ? blocks.get(at, y, z).canvas$shape() : SectionShapes.EMPTY, row >>> (at << 1) & 3);
                assertEquals(wanted ? SectionShapes.OTHER : SectionShapes.EMPTY, unknown >>> (at << 1) & 3);
            }

            final int maxY = Math.min(y + random.nextInt(3), 15);
            final int maxZ = Math.min(z + random.nextInt(3), 15);
            boolean open = true;
            boolean air = true;
            boolean other = false;
            boolean solid = false;
            for (int atX = minX; atX <= maxX; ++atX) {
                for (int atY = y; atY <= maxY; ++atY) {
                    for (int atZ = z; atZ <= maxZ; ++atZ) {
                        final BlockState there = blocks.get(atX, atY, atZ);
                        assertEquals(there.canvas$shape(), shapes.at(atX, atY, atZ));
                        open &= there.moonrise$emptyContextCollisionShape() && there.canvas$noInsideEffect && there.getFluidState().isEmpty();
                        air &= there.isAir();
                        other |= there.canvas$shape() == SectionShapes.OTHER;
                        solid |= there.canvas$shape() == SectionShapes.OTHER || there.canvas$shape() == SectionShapes.CUBE;
                    }
                }
            }
            assertEquals(open, shapes.areOpen(minX, y, z, maxX, maxY, maxZ));
            assertEquals(air, shapes.areAir(minX, y, z, maxX, maxY, maxZ));
            assertEquals(other, shapes.haveOther(minX, y, z, maxX, maxY, maxZ));
            assertEquals(solid, shapes.haveSolid(minX, y, z, maxX, maxY, maxZ));
        }
    }
}
