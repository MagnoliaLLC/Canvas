package io.canvasmc.canvas.world.levelgen;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensitySamplerSet;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;
import org.bukkit.support.RegistryHelper;
import org.bukkit.support.environment.VanillaFeature;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that reading densities by cell gives the ones that sampling each block on its own gives.
 */
@VanillaFeature
public class CellDensityTest {
    private static final long SEED = 20261013L;

    @Test
    public void givesTheSameInTheOverworld() {
        assertGivesTheSame(NoiseGeneratorSettings.OVERWORLD);
    }

    @Test
    public void givesTheSameInAmplifiedWorlds() {
        assertGivesTheSame(NoiseGeneratorSettings.AMPLIFIED);
    }

    @Test
    public void givesTheSameInTheNether() {
        assertGivesTheSame(NoiseGeneratorSettings.NETHER);
    }

    @Test
    public void givesTheSameInTheEnd() {
        assertGivesTheSame(NoiseGeneratorSettings.END);
    }

    private static void assertGivesTheSame(final ResourceKey<NoiseGeneratorSettings> key) {
        final HolderLookup.Provider registries = RegistryHelper.registryAccess();
        final NoiseGeneratorSettings settings = registries.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(key).value();
        final RandomState randomState = RandomState.createForTesting(registries.lookupOrThrow(Registries.NOISE), SEED, settings);
        final DensityFunction density = settings.noiseRouter().finalDensity();
        final NoiseSettings noise = settings.noiseSettings();

        int settled = 0;
        for (int chunk = 0; chunk < 6; chunk++) {
            final DensityVolume volume = new DensityVolume(16, noise.height(), 16, (chunk * 37 - 90) * 16, noise.minY(), (chunk * 53 - 120) * 16);
            final DensitySamplerSet byCell = randomState.samplersWithContext(SamplerContext.builder().enableCaches().build());
            final DensitySamplerSet whole = randomState.samplersWithContext(SamplerContext.builder().enableCaches().build());
            final CellDensity.Cells cells = byCell.canvas$byCell(density, volume);
            assertNotNull(cells);

            try (ScopedDensityBuffer sampled = whole.get(density).sampleVolume(volume)) {
                for (int x = 0; x < 16; x++) {
                    for (int z = 0; z < 16; z++) {
                        int lowestEmpty = 0;
                        for (int y = 0; y < volume.sizeY(); y++) {
                            final float expected = sampled.get(volume.indexUnchecked(x, y, z));
                            final int cell = cells.cellOf(x, y, z);
                            assertTrue(cells.highest(cell) >= expected);
                            if (cells.solid(cell)) {
                                assertTrue(expected > 0.0F);
                                settled++;
                            } else if (cells.empty(cell)) {
                                assertTrue(expected <= 0.0F);
                                settled++;
                            }

                            if (expected > 0.0F) {
                                lowestEmpty = y + 1;
                            }
                            assertEquals(lowestEmpty, cells.emptyDownTo(x, y, z));
                            assertEquals(Float.floatToRawIntBits(expected), Float.floatToRawIntBits(cells.at(x, y, z)));
                        }
                    }
                }
            }
        }
        assertTrue(settled > 0);
    }
}
