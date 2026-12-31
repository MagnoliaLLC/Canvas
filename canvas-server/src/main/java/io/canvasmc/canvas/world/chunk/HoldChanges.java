package io.canvasmc.canvas.world.chunk;

import ca.spottedleaf.moonrise.common.util.CoordinateUtils;
import it.unimi.dsi.fastutil.bytes.ByteArrayList;
import it.unimi.dsi.fastutil.longs.LongArrayList;

/**
 * The chunks one player takes from one stage to another, in order, until they are applied to the {@link HeldChunks} of
 * the world. Used by the thread ticking the player.
 */
public final class HoldChanges {

    private static final int STAGE_BITS = 2;
    private static final byte APPLIED = HeldChunks.NONE;

    private final LongArrayList chunks = new LongArrayList();
    private final ByteArrayList stages = new ByteArrayList();

    public void add(final long chunk, final int from, final int to) {
        if (from == to) {
            throw new IllegalArgumentException("Chunk stays at stage " + from);
        }
        this.chunks.add(chunk);
        this.stages.add((byte) (from << STAGE_BITS | to));
    }

    public boolean isEmpty() {
        return this.chunks.isEmpty();
    }

    public int size() {
        return this.chunks.size();
    }

    public void clear() {
        this.chunks.clear();
        this.stages.clear();
    }

    long chunk(final int index) {
        return this.chunks.getLong(index);
    }

    int from(final int index) {
        return this.stages.getByte(index) >> STAGE_BITS;
    }

    int to(final int index) {
        return this.stages.getByte(index) & (1 << STAGE_BITS) - 1;
    }

    public boolean isApplied(final int index) {
        return this.stages.getByte(index) == APPLIED;
    }

    void setApplied(final int index) {
        this.stages.set(index, APPLIED);
    }

    /**
     * Returns the key of the area with the given side that the changed chunk is in.
     */
    public long area(final int index, final int shift) {
        final long chunk = this.chunks.getLong(index);
        return CoordinateUtils.getChunkKey(CoordinateUtils.getChunkX(chunk) >> shift, CoordinateUtils.getChunkZ(chunk) >> shift);
    }
}
