package io.canvasmc.canvas.world.levelgen;

import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import org.bukkit.support.RegistryHelper;
import org.bukkit.support.environment.VanillaFeature;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that a biome knows its features the first time it is asked and every time after.
 */
@VanillaFeature
public class BiomeFeaturesTest {

    @Test
    public void findsWhatTheBiomeHas() {
        final Registry<PlacedFeature> placedRegistry = RegistryHelper.registryAccess().lookupOrThrow(Registries.PLACED_FEATURE);
        final List<Holder.Reference<PlacedFeature>> all = placedRegistry.listElements().limit(20).toList();
        assertTrue(all.size() >= 10);

        final BiomeGenerationSettings.PlainBuilder builder = new BiomeGenerationSettings.PlainBuilder();
        for (int i = 0; i < 5; ++i) {
            builder.addFeature(GenerationStep.Decoration.VEGETAL_DECORATION, all.get(i));
        }
        final BiomeGenerationSettings settings = builder.build();

        for (int i = 0; i < 5; ++i) {
            assertTrue(settings.hasFeature(all.get(i).value()));
            assertTrue(settings.hasFeature(all.get(i).value()));
        }
        for (int i = 5; i < 10; ++i) {
            assertFalse(settings.hasFeature(all.get(i).value()));
            assertFalse(settings.hasFeature(all.get(i).value()));
        }
        // an equal one that is not the same object is had as well
        final PlacedFeature original = all.get(0).value();
        final PlacedFeature equalCopy = new PlacedFeature(original.feature(), List.copyOf(original.placement()));
        assertEquals(original, equalCopy);
        assertTrue(settings.hasFeature(equalCopy));
        assertTrue(settings.hasFeature(equalCopy));
    }
}
