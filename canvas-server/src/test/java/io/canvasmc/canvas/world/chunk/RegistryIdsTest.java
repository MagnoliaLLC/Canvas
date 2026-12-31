package io.canvasmc.canvas.world.chunk;

import com.mojang.serialization.Lifecycle;
import net.minecraft.core.DefaultedMappedRegistry;
import net.minecraft.core.Holder;
import net.minecraft.core.IdMap;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.bukkit.support.environment.VanillaFeature;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that ids kept with what they are for are those of the registry.
 */
@VanillaFeature
public class RegistryIdsTest {

    @Test
    public void findsTheIdOfEverything() {
        int count = 0;
        for (final BlockState state : Block.BLOCK_STATE_REGISTRY) {
            final int id = Block.BLOCK_STATE_REGISTRY.getId(state);
            assertEquals(state.canvas$id, id);
            assertEquals(state, Block.BLOCK_STATE_REGISTRY.byId(id));
            ++count;
        }
        assertTrue(count > 1000);
        assertEquals(-1, Block.BLOCK_STATE_REGISTRY.getId(null));

        final IdMap<Holder<Block>> blockHolderMap = BuiltInRegistries.BLOCK.asHolderIdMap();
        assertEquals(BuiltInRegistries.BLOCK.getId(Blocks.STONE), blockHolderMap.getId(BuiltInRegistries.BLOCK.wrapAsHolder(Blocks.STONE)));
        assertEquals(BuiltInRegistries.BLOCK.getId(Blocks.DIAMOND_BLOCK), blockHolderMap.getId(Holder.direct(Blocks.DIAMOND_BLOCK)));

        final ResourceKey<Registry<String>> key = ResourceKey.createRegistryKey(Identifier.fromNamespaceAndPath("canvas", "test_reg"));
        final DefaultedMappedRegistry<String> reg = new DefaultedMappedRegistry<>("canvas:default", key, Lifecycle.stable(), true);
        final Holder.Reference<String> defHolder = reg.createIntrusiveHolder("default_val");
        reg.register(ResourceKey.create(key, Identifier.fromNamespaceAndPath("canvas", "default")), "default_val", RegistrationInfo.BUILT_IN);
        final Holder.Reference<String> unregisteredIntrusive = reg.createIntrusiveHolder("unregistered_val");
        final ResourceKey<String> standAloneKey = ResourceKey.create(key, Identifier.fromNamespaceAndPath("canvas", "standalone"));
        final Holder.Reference<String> unboundStandAlone = Holder.Reference.createStandAlone(reg, standAloneKey);

        final IdMap<Holder<String>> idMap = reg.asHolderIdMap();
        assertEquals(0, idMap.getId(defHolder));
        // the default
        assertEquals(0, idMap.getId(unregisteredIntrusive));
        assertThrows(IllegalStateException.class, () -> idMap.getId(unboundStandAlone));

        // has no value before the registry is frozen
        final MappedRegistry<String> plain = new MappedRegistry<>(key, Lifecycle.stable(), false);
        final Holder.Reference<String> preFreeze = plain.register(standAloneKey, "bound_after_freeze", RegistrationInfo.BUILT_IN);
        final IdMap<Holder<String>> plainMap = plain.asHolderIdMap();
        assertThrows(IllegalStateException.class, () -> plainMap.getId(preFreeze));
        plain.freeze();
        assertEquals(0, preFreeze.canvas$id);
        assertEquals(0, plainMap.getId(preFreeze));
        assertEquals(-1, plainMap.getId(Holder.direct("missing")));
    }
}
