package io.canvasmc.canvas.world.chunk;

import ca.spottedleaf.moonrise.common.list.ShortList;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.NyliumBlock;
import net.minecraft.world.level.block.SpreadingSnowyBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.LavaFluid;
import org.jspecify.annotations.Nullable;

/**
 * Tells which of a section's randomly ticking blocks could do something. Nearly all of them can't: grass has no bare dirt in
 * reach, lava nothing that burns. That stays so until a block near them changes, so until then they needn't be ticked.
 */
final class RestingBlocks {
    private static final int SIDE = 16;
    private static final int SPREADS_DOWN = 3; // how far grass reaches
    private static final int SPREADS_UP = 1;
    private static final int REACH = (1 << SPREADS_DOWN + SPREADS_UP + 1) - 1;
    private static final int COLUMNS = SIDE + 2;
    private static final int OPAQUE = 15;

    private final ServerLevel level;
    private final LevelChunk chunk;
    private final @Nullable LevelChunk[] around = new LevelChunk[9];
    private final int sectionIndex;
    private final int minY;
    private final PalettedContainer<BlockState> states;
    private final ShortList ticking;
    private @Nullable SpreadingSnowyBlock spreading; // what the bare spots are for
    private int @Nullable [] bare; // for each column, the heights it could spread to
    private @Nullable Boolean burns;

    private RestingBlocks(final ServerLevel level, final LevelChunk chunk, final int sectionIndex) {
        final LevelChunkSection section = chunk.getSection(sectionIndex);
        this.level = level;
        this.chunk = chunk;
        this.sectionIndex = sectionIndex;
        this.minY = chunk.getSectionYFromSectionIndex(sectionIndex) << 4;
        this.states = section.getStates();
        this.ticking = section.moonrise$getTickingBlockList();
        for (int index = 0; index < this.around.length; ++index) {
            this.around[index] = level.getChunkIfLoaded(chunk.locX + index % 3 - 1, chunk.locZ + index / 3 - 1);
        }
    }

    /**
     * Gets the blocks of a section which could do something when ticked
     *
     * @param level
     *     the world
     * @param chunk
     *     the chunk
     * @param sectionIndex
     *     which of its sections
     *
     * @return where they are, packed as in the section's own list
     */
    static short[] awakeIn(final ServerLevel level, final LevelChunk chunk, final int sectionIndex) {
        return new RestingBlocks(level, chunk, sectionIndex).awake();
    }

    /**
     * Gets if no water is on top of a chunk, so nothing in it freezes
     *
     * @param chunk
     *     the chunk
     *
     * @return {@code true} if there is none
     */
    static boolean isDryOnTop(final LevelChunk chunk) {
        int lowest = Integer.MAX_VALUE;
        for (int column = 0; column < SIDE * SIDE; ++column) {
            lowest = Math.min(lowest, chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, column & SIDE - 1, column >> 4));
        }
        for (int section = Math.max(chunk.getSectionIndex(lowest), 0); section < chunk.getSectionsCount(); ++section) {
            if (chunk.getSection(section).hasFluid()) {
                return false;
            }
        }

        return true;
    }

    private short[] awake() {
        final short[] awake = new short[this.ticking.size()];
        int count = 0;
        for (int index = 0; index < awake.length; ++index) {
            final short location = this.ticking.getRaw(index);
            if (!this.rests(this.states.get(location & 0xFFFF), location & SIDE - 1, location >>> 8 & SIDE - 1, location >>> 4 & SIDE - 1)) {
                awake[count++] = location;
            }
        }

        return Arrays.copyOf(awake, count);
    }

    private boolean rests(final BlockState state, final int x, final int y, final int z) {
        if (state.getBlock() instanceof final SpreadingSnowyBlock block) {
            return block.canvas$staysAlive(this.chunk, state, this.pos(x, y, z)) && !this.spreads(block, x, y, z);
        } else if (state.getBlock() instanceof final NyliumBlock block) {
            return block.canvas$staysAlive(this.level, state, this.pos(x, y, z));
        }

        return state.getFluidState().getType() instanceof LavaFluid && !this.burns();
    }

    private BlockPos pos(final int x, final int y, final int z) {
        return new BlockPos((this.chunk.locX << 4) + x, this.minY + y, (this.chunk.locZ << 4) + z);
    }

    private boolean spreads(final SpreadingSnowyBlock block, final int x, final int y, final int z) {
        if (this.bare == null || this.spreading != block) {
            this.spreading = block;
            this.bare = this.findBare(block);
        }

        int heights = 0;
        for (int column = x + z * COLUMNS, row = 0; row < 3; column += COLUMNS, ++row) {
            heights |= this.bare[column] | this.bare[column + 1] | this.bare[column + 2];
        }

        return (heights >>> y & REACH) != 0;
    }

    private int[] findBare(final SpreadingSnowyBlock block) {
        final int[] bare = new int[COLUMNS * COLUMNS];
        int lowest = SIDE - 1;
        int highest = 0;
        for (int index = 0; index < this.ticking.size(); ++index) {
            final int location = this.ticking.getRaw(index) & 0xFFFF;
            if (this.states.get(location).getBlock() == block) {
                lowest = Math.min(lowest, location >>> 8);
                highest = Math.max(highest, location >>> 8);
            }
        }

        for (int column = 0; column < bare.length; ++column) {
            final int x = column % COLUMNS - 1;
            final int z = column / COLUMNS - 1;
            final LevelChunk at = this.around[(x >> 4) + 1 + ((z >> 4) + 1) * 3];
            if (at == null) {
                continue; // nothing spreads into it, and once it loads that counts as a change
            }

            BlockState above = at.getBlockStateFinal(x, this.minY + highest + SPREADS_UP + 1, z);
            for (int y = highest + SPREADS_UP; y >= lowest - SPREADS_DOWN; --y) {
                final BlockState state = at.getBlockStateFinal(x, this.minY + y, z);
                if (above.getLightDampening() < OPAQUE && block.canvas$canSpreadTo(at, state, this.pos(x, y, z))) {
                    bare[column] |= 1 << y + SPREADS_DOWN;
                }
                above = state;
            }
        }

        return bare;
    }

    // lava lights what is up to three blocks beside and above it
    private boolean burns() {
        if (this.burns == null) {
            this.burns = false;
            for (final LevelChunk at : this.around) {
                for (int section = this.sectionIndex; at != null && section <= Math.min(this.sectionIndex + 1, at.getSectionsCount() - 1); ++section) {
                    this.burns |= at.getSection(section).maybeHas(BlockState::ignitedByLava);
                }
            }
        }

        return this.burns;
    }
}
