package io.canvasmc.canvas.world.chunk;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufAllocator;
import io.papermc.crumple.Crumple;
import io.papermc.crumple.CrumpleBuffers;
import io.papermc.crumple.compression.CrumpleCompressor;
import it.unimi.dsi.fastutil.io.FastByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import org.jspecify.annotations.Nullable;

/**
 * Writes the same format as {@code new DeflaterOutputStream(out)}, but holds the chunk until close and compresses it in
 * one go with crumple, as libdeflate can't compress a stream piece by piece. The buffer holding the chunk is
 * taken from the thread that opens the stream and handed back on close.
 *
 * @see DeflaterOutputStream
 */
public final class LibdeflateOutputStream extends OutputStream {

    private static final int INITIAL_CAPACITY = 8192;
    private static final int MAX_KEPT_CAPACITY = 1 << 20;
    private static final ThreadLocal<@Nullable FastByteArrayOutputStream> BUFFER = new ThreadLocal<>();

    private final OutputStream out;
    private @Nullable FastByteArrayOutputStream buffer;

    private LibdeflateOutputStream(final OutputStream out, final FastByteArrayOutputStream buffer) {
        this.out = out;
        this.buffer = buffer;
    }

    public static LibdeflateOutputStream wrap(final OutputStream out) {
        final FastByteArrayOutputStream kept = BUFFER.get();
        if (kept == null) {
            return new LibdeflateOutputStream(out, new FastByteArrayOutputStream(INITIAL_CAPACITY));
        }

        BUFFER.remove();
        return new LibdeflateOutputStream(out, kept);
    }

    private FastByteArrayOutputStream ensureOpen() {
        if (this.buffer == null) {
            throw new IllegalStateException("This stream is already closed");
        }

        return this.buffer;
    }

    @Override
    public void write(final int b) {
        this.ensureOpen().write(b);
    }

    @Override
    public void write(final byte[] b, final int off, final int len) {
        this.ensureOpen().write(b, off, len);
    }

    @Override
    public void close() throws IOException {
        final FastByteArrayOutputStream buffer = this.buffer;
        if (buffer == null) {
            return;
        }

        this.buffer = null;
        try (final CrumpleCompressor compressor = Crumple.compress().factory().create(Deflater.DEFAULT_COMPRESSION)) {
            this.compress(compressor, buffer);
        } catch (final DataFormatException ex) {
            throw new IOException("Failed to compress chunk", ex);
        }

        if (buffer.array.length <= MAX_KEPT_CAPACITY) {
            buffer.reset();
            BUFFER.set(buffer);
        }

        this.out.close();
    }

    private void compress(final CrumpleCompressor compressor, final FastByteArrayOutputStream buffer) throws IOException, DataFormatException {
        final ByteBuf uncompressed = CrumpleBuffers.preferredBuffer(ByteBufAllocator.DEFAULT, compressor, buffer.length);
        try {
            uncompressed.writeBytes(buffer.array, 0, buffer.length);
            final ByteBuf compressed = CrumpleBuffers.preferredBuffer(ByteBufAllocator.DEFAULT, compressor, INITIAL_CAPACITY + buffer.length);
            try {
                compressor.deflate(uncompressed, compressed);
                compressed.readBytes(this.out, compressed.readableBytes());
            } finally {
                compressed.release();
            }
        } finally {
            uncompressed.release();
        }
    }
}
