package io.canvasmc.canvas.world.entities;

import io.canvasmc.canvas.world.chunk.SectionChanges;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that a mob only rests for as long as nothing around it changed.
 */
@Normal
public class RestFingerprintTest {
    private static final AABB BOX = new AABB(4.0, 4.0, 4.0, 5.0, 6.0, 5.0);

    private PalettedContainer<BlockState> blocks;
    private RestFingerprint rest;

    @BeforeEach
    public void rest() {
        this.blocks = new PalettedContainer<>(Blocks.STONE.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
        final LevelChunkSection section = Mockito.mock(LevelChunkSection.class);
        Mockito.when(section.getStates()).thenReturn(this.blocks);
        final LevelChunk chunk = Mockito.mock(LevelChunk.class);
        Mockito.when(chunk.getSections()).thenReturn(new LevelChunkSection[] {section});
        final Level level = Mockito.mock(Level.class);
        Mockito.when(level.getChunkIfLoadedImmediately(0, 0)).thenReturn(chunk);
        this.rest = RestFingerprint.of(level, BOX, 4.5, 4.0, 4.5, Vec3.ZERO, 1.0, 1.0, 0.08);
        assertNotNull(this.rest);
        assertTrue(this.holds());
    }

    private boolean holds() {
        return this.rest.holds(4.5, 4.0, 4.5, Vec3.ZERO, BOX);
    }

    @Test
    public void endsWithABlock() {
        this.blocks.set(0, 0, 0, Blocks.AIR.defaultBlockState());
        assertFalse(this.holds());
    }

    @Test
    public void endsWithTheChunk() {
        this.blocks.canvas$countIn(new SectionChanges(), 0);
        assertFalse(this.holds());
    }
}
