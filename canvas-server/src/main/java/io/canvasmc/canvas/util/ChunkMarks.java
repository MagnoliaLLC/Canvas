package io.canvasmc.canvas.util;

import java.util.Arrays;
import net.minecraft.world.level.ChunkPos;

/**
 * Chunks one pass over a region is done with, so that whoever looks into the same chunk later in that pass can leave
 * it out without reading anything of it.
 *
 * <p>Chunks far apart share a place, the one marked last keeps it and the other counts as not marked again.
 */
public final class ChunkMarks {
    private static final int SIDE_BITS = 5;
    private static final int SIDE_MASK = (1 << SIDE_BITS) - 1;
    private static final long NONE = ChunkPos.pack(Integer.MIN_VALUE, Integer.MIN_VALUE);

    private final long[] marked = new long[1 << (SIDE_BITS << 1)];

    public ChunkMarks() {
        this.clear();
    }

    public void clear() {
        Arrays.fill(this.marked, NONE);
    }

    public void mark(final int chunkX, final int chunkZ) {
        this.marked[place(chunkX, chunkZ)] = ChunkPos.pack(chunkX, chunkZ);
    }

    public boolean isMarked(final int chunkX, final int chunkZ) {
        return this.marked[place(chunkX, chunkZ)] == ChunkPos.pack(chunkX, chunkZ);
    }

    private static int place(final int chunkX, final int chunkZ) {
        return (chunkZ & SIDE_MASK) << SIDE_BITS | chunkX & SIDE_MASK;
    }
}
