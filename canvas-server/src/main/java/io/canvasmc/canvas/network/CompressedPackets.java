package io.canvasmc.canvas.network;

import io.netty.buffer.ByteBuf;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.AtomicReferenceArray;
import org.jspecify.annotations.Nullable;

/**
 * The compressed form of packets that are sent more than once, such as a message to everyone, the chunks around a crowd and
 * what every player is sent when it joins, for every connection to copy instead of compressing them again.
 *
 * @implNote A digest takes a small part of the time compressing the packet does, so every packet gets one. A packet is known by the SHA-256 digest of its bytes, so nothing ever has to be told that a packet is outdated.
 *     Only one that was seen before is kept, and one that wasn't used for a while makes room for others first.
 */
public final class CompressedPackets {
    private static final int SLOTS = 1 << 14;
    private static final long MAX_BYTES = 16L << 20;
    private static final int DIGEST_LONGS = 4;
    private static final VarHandle LONG = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.nativeOrder());

    private static final AtomicReferenceArray<@Nullable Entry> ENTRIES = new AtomicReferenceArray<>(SLOTS);
    private static final AtomicLongArray SEEN = new AtomicLongArray(SLOTS);
    private static final AtomicLong BYTES = new AtomicLong();
    private static final AtomicInteger HAND = new AtomicInteger();
    private static final ThreadLocal<MessageDigest> DIGEST = ThreadLocal.withInitial(() -> {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (final NoSuchAlgorithmException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    });

    private CompressedPackets() {
    }

    /**
     * Gets what a packet is known by
     *
     * @param packet
     *     the packet, which is not read
     *
     * @return the digest
     */
    public static long[] digest(final ByteBuf packet) {
        final MessageDigest digest = DIGEST.get();
        for (final ByteBuffer part : packet.nioBuffers()) {
            digest.update(part);
        }

        final byte[] bytes = digest.digest();
        final long[] longs = new long[DIGEST_LONGS];
        for (int index = 0; index < DIGEST_LONGS; ++index) {
            longs[index] = (long) LONG.get(bytes, index * Long.BYTES);
        }
        return longs;
    }

    /**
     * Writes the compressed form of a packet, if there is one
     *
     * @param digest
     *     the packet's digest
     * @param out
     *     the buffer to write to
     *
     * @return {@code true} if it was written, {@code false} otherwise
     */
    public static boolean write(final long[] digest, final ByteBuf out) {
        final Entry entry = ENTRIES.get(slot(digest));
        if (entry == null || !entry.is(digest)) {
            return false;
        }

        entry.used = true;
        out.writeBytes(entry.compressed);
        return true;
    }

    /**
     * Keeps the compressed form of a packet, if the packet was seen before
     *
     * @param digest
     *     the packet's digest
     * @param out
     *     the buffer it was written to
     * @param start
     *     where it starts in there
     */
    public static void offer(final long[] digest, final ByteBuf out, final int start) {
        final int slot = slot(digest);
        if (SEEN.getAndSet(slot, digest[1]) != digest[1]) {
            return;
        }

        final byte[] compressed = new byte[out.writerIndex() - start];
        out.getBytes(start, compressed);
        final Entry replaced = ENTRIES.getAndSet(slot, new Entry(digest, compressed));
        BYTES.getAndAdd(compressed.length - (replaced == null ? 0 : replaced.compressed.length));
        for (int left = SLOTS << 1; left > 0 && BYTES.get() > MAX_BYTES; --left) {
            makeRoom(HAND.getAndIncrement() & SLOTS - 1);
        }
    }

    private static void makeRoom(final int slot) {
        final Entry entry = ENTRIES.get(slot);
        if (entry == null) {
            return;
        }
        if (entry.used) {
            entry.used = false;
        } else if (ENTRIES.compareAndSet(slot, entry, null)) {
            BYTES.getAndAdd(-entry.compressed.length);
        }
    }

    private static int slot(final long[] digest) {
        return (int) digest[0] & SLOTS - 1;
    }

    private static final class Entry {
        private final long[] digest;
        private final byte[] compressed;
        private volatile boolean used = true;

        private Entry(final long[] digest, final byte[] compressed) {
            this.digest = digest;
            this.compressed = compressed;
        }

        private boolean is(final long[] digest) {
            return Arrays.equals(this.digest, digest);
        }
    }
}
