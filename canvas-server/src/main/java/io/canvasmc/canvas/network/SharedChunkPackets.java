package io.canvasmc.canvas.network;

import io.papermc.paper.antixray.ChunkPacketBlockController;
import it.unimi.dsi.fastutil.objects.Reference2ObjectLinkedOpenHashMap;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jspecify.annotations.Nullable;

/**
 * What a region's chunks are sent as, so that a chunk several players walk up to is only read and written once until it
 * changes. A chunk is only held on to once it was asked for again, and only while it keeps being asked for.
 */
public final class SharedChunkPackets {

    private static final int KEPT_TICKS = 20;

    private final Reference2ObjectLinkedOpenHashMap<LevelChunk, Entry> entries = new Reference2ObjectLinkedOpenHashMap<>(); // the longest unused first
    private final List<Entry> used = new ArrayList<>();
    private boolean open;
    private int tick;

    private static ClientboundLevelChunkWithLightPacket create(final LevelChunk chunk, final boolean modifyBlocks) {
        return new ClientboundLevelChunkWithLightPacket(chunk, chunk.getLevel().getLightEngine(), null, null, modifyBlocks);
    }

    /**
     * Starts sharing packets, until {@link #close()}
     */
    public void open() {
        this.open = true;
        ++this.tick;
    }

    public void close() {
        this.open = false;
        for (final Entry entry : this.used) {
            entry.release();
        }
        this.used.clear();
        while (!this.entries.isEmpty() && this.tick - this.entries.get(this.entries.firstKey()).usedAt > KEPT_TICKS) {
            this.entries.removeFirst();
        }
    }

    /**
     * Gets the packet to send a chunk with
     *
     * @param chunk
     *     the chunk
     * @param modifyBlocks
     *     whether its blocks may be hidden from the receiver
     *
     * @return the packet
     */
    public ClientboundLevelChunkWithLightPacket get(final LevelChunk chunk, final boolean modifyBlocks) {
        if (!this.open) {
            return create(chunk, modifyBlocks);
        }

        final int changes = chunk.canvas$changes(); // read first, light may still change while it is written
        Entry entry = this.entries.getAndMoveToLast(chunk);
        if (entry == null) {
            entry = new Entry(this.tick);
            this.entries.putAndMoveToLast(chunk, entry);
            this.used.add(entry);
        } else if (entry.usedAt != this.tick) {
            entry.usedAt = this.tick;
            entry.askedAgain = true;
            this.used.add(entry);
        }
        if (entry.changes != changes) {
            entry.changes = changes;
            entry.plain = null;
            entry.modified = null;
        }
        return entry.get(chunk, modifyBlocks);
    }

    private static final class Entry {
        private int changes;
        private int blockEntityChanges;
        private int usedAt;
        private int writtenAt;
        private boolean askedAgain;
        private final @Nullable LevelChunk[] around = new LevelChunk[4]; // what is hidden depends on them too
        private final int[] aroundChanges = new int[4];
        private @Nullable ClientboundLevelChunkWithLightPacket plain;
        private @Nullable ClientboundLevelChunkWithLightPacket modified;

        private Entry(final int tick) {
            this.usedAt = tick;
        }

        private ClientboundLevelChunkWithLightPacket get(final LevelChunk chunk, final boolean modifyBlocks) {
            // without anything to hide both are the same
            final boolean mayHide = chunk.getLevel().chunkPacketBlockController != ChunkPacketBlockController.NO_OPERATION_INSTANCE;
            final int blockEntityChanges = chunk.canvas$blockEntityChanges();
            if (this.writtenAt != this.usedAt || this.blockEntityChanges != blockEntityChanges) {
                // what block entities show may change without the chunk being told
                this.writtenAt = this.usedAt;
                this.blockEntityChanges = blockEntityChanges;
                this.plain = this.plain == null ? null : this.plain.canvas$withBlockEntitiesOf(chunk);
                if (mayHide) {
                    this.modified = this.readAround(chunk) && this.modified != null ? withBlockEntitiesOf(chunk, this.modified) : null;
                }
            }

            final boolean hides = modifyBlocks && mayHide;
            ClientboundLevelChunkWithLightPacket packet = hides ? this.modified : this.plain;
            if (packet == null) {
                packet = create(chunk, modifyBlocks);
                if (hides) {
                    this.modified = packet;
                } else {
                    this.plain = packet;
                }
            }
            return packet;
        }

        private static @Nullable ClientboundLevelChunkWithLightPacket withBlockEntitiesOf(final LevelChunk chunk, final ClientboundLevelChunkWithLightPacket modified) {
            // until it is ready its blocks may not be hidden yet, and only the packet itself waits for that
            final ClientboundLevelChunkWithLightPacket packet = modified.canvas$withBlockEntitiesOf(chunk);
            return packet == modified || modified.isReady() ? packet : null;
        }

        /**
         * Reads the chunks around the entry's one
         *
         * @param chunk
         *     the entry's chunk
         *
         * @return {@code true} if they are what they were the last time, {@code false} otherwise
         */
        private boolean readAround(final LevelChunk chunk) {
            final int x = chunk.locX;
            final int z = chunk.locZ;
            return this.readSide(0, chunk.getLevel().getChunkIfLoaded(x - 1, z))
                & this.readSide(1, chunk.getLevel().getChunkIfLoaded(x + 1, z))
                & this.readSide(2, chunk.getLevel().getChunkIfLoaded(x, z - 1))
                & this.readSide(3, chunk.getLevel().getChunkIfLoaded(x, z + 1));
        }

        private boolean readSide(final int side, final @Nullable LevelChunk chunk) {
            final int changes = chunk == null ? 0 : chunk.canvas$changes();
            final boolean same = this.around[side] == chunk && this.aroundChanges[side] == changes;
            this.around[side] = chunk;
            this.aroundChanges[side] = changes;
            return same;
        }

        private void release() {
            if (!this.askedAgain) {
                this.plain = null;
                this.modified = null;
            }
        }
    }
}
