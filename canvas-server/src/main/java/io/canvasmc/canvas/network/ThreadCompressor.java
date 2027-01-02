package io.canvasmc.canvas.network;

import io.netty.buffer.ByteBuf;
import io.netty.util.concurrent.FastThreadLocal;
import io.papermc.crumple.BufferPreference;
import io.papermc.crumple.Crumple;
import io.papermc.crumple.compression.CrumpleCompressor;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.DataFormatException;

/**
 * A compressor for all connections, with the native state of it kept once for each thread that compresses.
 *
 * @implNote Nothing of a packet is left in the state once it was compressed, and a connection of its own would hold up to half
 *     a megabyte of it.
 */
public final class ThreadCompressor implements CrumpleCompressor {
    private static final Map<Integer, ThreadCompressor> BY_LEVEL = new ConcurrentHashMap<>();

    private final FastThreadLocal<CrumpleCompressor> local;
    private final BufferPreference preference;

    private ThreadCompressor(final int level) {
        this.local = new FastThreadLocal<>() {
            @Override
            protected CrumpleCompressor initialValue() {
                return Crumple.compress().factory().create(level);
            }

            @Override
            protected void onRemoval(final CrumpleCompressor compressor) {
                compressor.close();
            }
        };
        this.preference = Crumple.compress().factory().bufferPreference();
    }

    /**
     * Gets the compressor of a level
     *
     * @param level
     *     the level, {@code -1} for the default
     *
     * @return the compressor
     */
    public static ThreadCompressor of(final int level) {
        return BY_LEVEL.computeIfAbsent(level, ThreadCompressor::new);
    }

    @Override
    public void inflate(final ByteBuf compressed, final ByteBuf uncompressed, final int size) throws DataFormatException {
        this.local.get().inflate(compressed, uncompressed, size);
    }

    @Override
    public void deflate(final ByteBuf uncompressed, final ByteBuf compressed) throws DataFormatException {
        this.local.get().deflate(uncompressed, compressed);
    }

    @Override
    public BufferPreference bufferPreference() {
        return this.preference;
    }

    /**
     * Does nothing, as the other connections still need it
     */
    @Override
    public void close() {
    }
}
