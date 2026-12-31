package io.canvasmc.canvas.network;

import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundBuffer;
import io.netty.channel.ChannelPromise;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Queue;
import net.minecraft.network.Connection;
import org.jspecify.annotations.Nullable;

/**
 * Keeps what a slow client is sent until its socket takes more. What is broadcast isn't copied for the client while it waits,
 * a bit per packet tells which ones of everyone's are its.
 *
 * @implNote A pipeline only gets one once its client falls behind, right behind the prepender. Everything that is written
 *     while something waits queues behind it, so that the client gets it all in the order it was written.
 */
public final class UnsentWrites extends ChannelDuplexHandler {
    private static final String NAME = "canvas_unsent_writes";
    private static final long MAX_UNSENT_BYTES = 128L * 1024L; // more than netty's mark, which tells once most of it is gone

    private final Connection connection;
    private final Queue<Object> waiting = new ArrayDeque<>(); // packets, or a write
    private volatile boolean empty = true;
    private @Nullable Packets last; // while it is the last one waiting

    private UnsentWrites(final Connection connection) {
        this.connection = connection;
    }

    /**
     * Gets where to keep what a client is broadcast now
     *
     * @param connection
     *     the client's connection
     * @param prepender
     *     the prepender in its pipeline
     *
     * @return where to keep it, or {@code null} if the client isn't behind and it can be written
     */
    static @Nullable UnsentWrites ofSlow(final Connection connection, final ChannelHandlerContext prepender) {
        final UnsentWrites writes = connection.canvas$unsentWrites;
        if ((writes == null || writes.empty) && unsentBytes(prepender.channel()) < MAX_UNSENT_BYTES) {
            return null;
        }
        if (writes != null) {
            return writes;
        }

        final UnsentWrites added = new UnsentWrites(connection);
        prepender.pipeline().addBefore(prepender.name(), NAME, added);
        connection.canvas$unsentWrites = added;
        return added;
    }

    /**
     * Gets how much of what was written to the channel its socket didn't take yet
     *
     * @param channel
     *     the channel
     *
     * @return the number of bytes, zero for a closed channel
     */
    public static long unsentBytes(final @Nullable Channel channel) {
        final Channel.Unsafe unsafe = channel == null ? null : channel.unsafe();
        final ChannelOutboundBuffer unsent = unsafe == null ? null : unsafe.outboundBuffer();
        return unsent == null ? 0L : unsent.totalPendingWriteBytes();
    }

    /**
     * Gets if nothing waits, from any thread
     *
     * @return {@code true} if nothing does, {@code false} otherwise
     */
    public boolean isEmpty() {
        return this.empty;
    }

    /**
     * Keeps a packet that was broadcast
     *
     * @param bytes
     *     the bytes of everything that was broadcast with it
     * @param ends
     *     where each packet ends in them
     * @param entry
     *     the packet's number
     */
    void keep(final byte[] bytes, final int[] ends, final int entry) {
        if (this.last == null || this.last.ends != ends || this.last.bytes != bytes) {
            this.last = new Packets(bytes, ends, entry & -BroadcastLog.BLOCK);
            this.waiting.add(this.last);
            this.empty = false;
        }
        this.last.add(entry);
    }

    @Override
    public void write(final ChannelHandlerContext context, final Object message, final ChannelPromise promise) {
        if (this.empty) {
            context.write(message, promise);
            return;
        }

        this.last = null;
        this.waiting.add(new Write(message, promise));
    }

    @Override
    public void flush(final ChannelHandlerContext context) {
        context.flush();
        this.writeWaiting(context, MAX_UNSENT_BYTES);
    }

    @Override
    public void channelWritabilityChanged(final ChannelHandlerContext context) {
        if (context.channel().isWritable()) {
            this.writeWaiting(context, MAX_UNSENT_BYTES);
        }
        context.fireChannelWritabilityChanged();
    }

    private void writeWaiting(final ChannelHandlerContext context, final long maxUnsentBytes) {
        if (this.empty) {
            return;
        }

        boolean wrote = false;
        while (unsentBytes(context.channel()) < maxUnsentBytes) {
            final Object next = this.waiting.poll();
            if (next == null) {
                this.empty = true;
                break;
            }

            wrote = true;
            if (next == this.last) {
                this.last = null;
            }
            if (next instanceof final Write write) {
                context.write(write.message, write.promise);
            } else if (context.channel().isActive()) {
                BroadcastWriter.write((Packets) next, context);
            }
        }
        if (wrote) {
            context.flush();
        }
    }

    // once the channel is closed this only releases what waits
    @Override
    public void handlerRemoved(final ChannelHandlerContext context) {
        this.connection.canvas$unsentWrites = null;
        this.writeWaiting(context, Long.MAX_VALUE);
    }

    private record Write(Object message, ChannelPromise promise) {
    }

    /**
     * The packets of one log that a client is still to get.
     */
    static final class Packets {
        private final byte[] bytes;
        private final int[] ends;
        private final int firstEntry;
        private long[] kept = new long[4]; // per block of entries

        private Packets(final byte[] bytes, final int[] ends, final int firstEntry) {
            this.bytes = bytes;
            this.ends = ends;
            this.firstEntry = firstEntry;
        }

        private void add(final int entry) {
            final int block = (entry - this.firstEntry) / BroadcastLog.BLOCK;
            if (block >= this.kept.length) {
                this.kept = Arrays.copyOf(this.kept, Math.max(block + 1, this.kept.length << 1));
            }
            this.kept[block] |= 1L << entry;
        }

        byte[] bytes() {
            return this.bytes;
        }

        int[] ends() {
            return this.ends;
        }

        int firstEntry() {
            return this.firstEntry;
        }

        int blocks() {
            return this.kept.length;
        }

        long kept(final int block) {
            return this.kept[block];
        }
    }
}
