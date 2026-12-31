package io.canvasmc.canvas.world.chunk;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.bukkit.support.RegistryHelper;
import org.bukkit.support.environment.VanillaFeature;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that a chunk whose sections and light are only created once asked for never shows that they weren't there.
 */
@VanillaFeature
public class LateSectionsTest {
    private static final LevelHeightAccessor HEIGHT = LevelHeightAccessor.create(-64, 384);

    private static ProtoChunk create(final LevelChunkSection[] sections) {
        final PalettedContainerFactory containers = PalettedContainerFactory.create(RegistryHelper.registryAccess().lookupOrThrow(Registries.BIOME));
        return sections == null
            ? new ProtoChunk(new ChunkPos(3, -5), UpgradeData.EMPTY, HEIGHT, containers, null)
            : new ProtoChunk(new ChunkPos(3, -5), UpgradeData.EMPTY, sections, new net.minecraft.world.ticks.ProtoChunkTicks<>(), new net.minecraft.world.ticks.ProtoChunkTicks<>(), HEIGHT, containers, null);
    }

    @Test
    public void readsAsEmpty() {
        assertTrue(create(null).getBlockState(new BlockPos(50, 70, -75)).isAir());
        assertTrue(create(null).getFluidState(new BlockPos(50, 70, -75)).isEmpty());
        assertEquals(-1, create(null).getHighestFilledSectionIndex());
        final ProtoChunk withBiomes = create(null);
        withBiomes.setPersistedStatus(ChunkStatus.BIOMES);
        assertNotNull(withBiomes.getBiome(50, 70, -75));
        assertEquals(24, create(null).getSections().length);
        assertTrue(create(null).getSection(23).hasOnlyAir());
    }

    @Test
    public void keepsWhatIsSet() {
        final ProtoChunk chunk = create(null);
        assertNull(chunk.canvas$getCreatedSections());
        chunk.setBlockState(new BlockPos(50, 70, -75), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
        assertSame(Blocks.STONE.defaultBlockState(), chunk.getBlockState(new BlockPos(50, 70, -75)));
        assertSame(chunk.getSections(), chunk.canvas$getCreatedSections());
        assertEquals(8, chunk.getHighestFilledSectionIndex());
    }

    @Test
    public void keepsWhatItIsGiven() {
        final LevelChunkSection[] sections = new LevelChunkSection[24];
        sections[4] = create(null).getSection(4);
        final ProtoChunk chunk = create(sections);
        assertNotNull(chunk.canvas$getCreatedSections());
        assertSame(sections[4], chunk.getSection(4));
        assertNotNull(chunk.getSection(5));
    }

    @Test
    public void createsLightOnce() {
        final ProtoChunk chunk = create(null);
        assertNull(chunk.canvas$getCreatedBlockNibbles());
        assertNull(chunk.canvas$getCreatedSkyNibbles());
        assertEquals(26, chunk.starlight$getBlockNibbles().length);
        assertTrue(chunk.starlight$getSkyNibbles()[3].isNullNibbleVisible());
        assertSame(chunk.starlight$getBlockNibbles(), chunk.canvas$getCreatedBlockNibbles());
        assertSame(chunk.starlight$getSkyNibbles(), chunk.canvas$getCreatedSkyNibbles());
    }

    @Test
    public void createsTheSameForEveryThread() throws Exception {
        final int threads = 4;
        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            for (int round = 0; round < 500; ++round) {
                final ProtoChunk chunk = create(null);
                final CyclicBarrier start = new CyclicBarrier(threads);
                final List<Future<Object[]>> seen = new ArrayList<>();
                for (int thread = 0; thread < threads; ++thread) {
                    seen.add(executor.submit(() -> {
                        start.await();
                        return new Object[]{chunk.getSection(11), chunk.getSection(23), chunk.starlight$getBlockNibbles(), chunk.starlight$getSkyNibbles()};
                    }));
                }
                final Object[] expected = seen.getFirst().get();
                for (final Future<Object[]> other : seen) {
                    for (int index = 0; index < expected.length; ++index) {
                        assertNotNull(other.get()[index]);
                        assertSame(expected[index], other.get()[index]);
                    }
                }
            }
        }
    }
}
