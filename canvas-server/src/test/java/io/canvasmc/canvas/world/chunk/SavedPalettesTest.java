package io.canvasmc.canvas.world.chunk;

import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import org.bukkit.support.RegistryHelper;
import org.bukkit.support.environment.VanillaFeature;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Checks that the blocks and biomes of a section are saved as the codecs save them.
 */
@VanillaFeature
public class SavedPalettesTest {

    @Test
    public void writesWhatTheCodecWrites() {
        final Registry<Biome> biomeRegistry = RegistryHelper.registryAccess().lookupOrThrow(Registries.BIOME);
        final PalettedContainerFactory factory = PalettedContainerFactory.create(biomeRegistry);

        checkBlocks(factory, factory.createForBlockStates());

        final PalettedContainer<BlockState> singleProps = factory.createForBlockStates();
        final BlockState fancyStair = Blocks.OAK_STAIRS.defaultBlockState()
            .setValue(StairBlock.FACING, Direction.EAST)
            .setValue(BlockStateProperties.WATERLOGGED, true);
        for (int i = 0; i < 4096; ++i) {
            singleProps.set(i, fancyStair);
        }
        checkBlocks(factory, singleProps);

        final PalettedContainer<BlockState> mixed = factory.createForBlockStates();
        final List<BlockState> samples = List.of(
            Blocks.AIR.defaultBlockState(),
            Blocks.STONE.defaultBlockState(),
            Blocks.GRASS_BLOCK.defaultBlockState(),
            Blocks.GRASS_BLOCK.defaultBlockState().setValue(BlockStateProperties.SNOWY, true),
            Blocks.OAK_LOG.defaultBlockState(),
            Blocks.OAK_LOG.defaultBlockState().setValue(BlockStateProperties.AXIS, Direction.Axis.X),
            fancyStair,
            Blocks.REDSTONE_WIRE.defaultBlockState().setValue(BlockStateProperties.POWER, 15),
            Blocks.WATER.defaultBlockState().setValue(BlockStateProperties.LEVEL, 7)
        );
        for (int i = 0; i < 4096; ++i) {
            mixed.set(i, samples.get(i % samples.size()));
        }
        checkBlocks(factory, mixed);

        final PalettedContainer<BlockState> large = factory.createForBlockStates();
        int placed = 0;
        for (final BlockState state : Block.BLOCK_STATE_REGISTRY) {
            large.set(placed++, state);
            if (placed >= 600) {
                break;
            }
        }
        checkBlocks(factory, large);

        final PalettedContainer<Holder<Biome>> singleBiome = factory.createForBiomes();
        checkBiomes(factory, singleBiome);

        final PalettedContainer<Holder<Biome>> multiBiome = factory.createForBiomes();
        final List<Holder<Biome>> biomeSamples = List.of(
            biomeRegistry.getOrThrow(Biomes.PLAINS),
            biomeRegistry.getOrThrow(Biomes.DESERT),
            biomeRegistry.getOrThrow(Biomes.DEEP_DARK),
            biomeRegistry.getOrThrow(Biomes.OCEAN)
        );
        for (int i = 0; i < 4096; ++i) {
            multiBiome.set(i, biomeSamples.get((i / 7) % biomeSamples.size()));
        }
        checkBiomes(factory, multiBiome);
    }

    private static void checkBlocks(final PalettedContainerFactory factory, final PalettedContainer<BlockState> blocks) {
        final CompoundTag section = new CompoundTag();
        SerializableChunkData.canvas$writeBlockStates(section, blocks, factory.blockStatesStrategy(), factory.blockStatesContainerCodec());
        final Tag written = section.get("block_states");
        assertEquals(factory.blockStatesContainerCodec().encodeStart(NbtOps.INSTANCE, blocks).getOrThrow(), written);

        final PalettedContainer<BlockState> read = factory.blockStatesContainerCodec().parse(NbtOps.INSTANCE, written).getOrThrow();
        for (int index = 0; index < 4096; ++index) {
            assertEquals(blocks.get(index), read.get(index));
        }
    }

    private static void checkBiomes(final PalettedContainerFactory factory, final PalettedContainer<Holder<Biome>> biomes) {
        final CompoundTag section = new CompoundTag();
        SerializableChunkData.canvas$writeBiomes(section, "biomes", biomes, factory.biomeStrategy(), factory.biomeContainerCodec());
        assertEquals(factory.biomeContainerCodec().encodeStart(NbtOps.INSTANCE, biomes).getOrThrow(), section.get("biomes"));
    }
}
