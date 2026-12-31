package io.canvasmc.canvas.util;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Joins the small packets written between two flushes into one buffer, so the socket is handed a few buffers instead of
 * one per packet. A packet is copied behind the ones before it into the first one's own buffer, which leaves a packet
 * flushed alone untouched.
 *
 * @implNote This is the last handler before the socket, so it sees packets already framed and encrypted, and the bytes
 *     sent are the same. A held packet reaches the channel at the next flush, as an unflushed one does, or before a
 *     packet too large to join it.
 */
public final class PacketMerger extends ChannelOutboundHandlerAdapter {
    private static final int MAX_PACKET_SIZE = 1024;
    private static final int MAX_MERGED_SIZE = 16384;

    private @Nullable ByteBuf held;
    private @Nullable ChannelPromise heldPromise;
    private @Nullable List<ChannelPromise> joinedPromises;

    @Override
    public void write(final ChannelHandlerContext ctx, final Object msg, final ChannelPromise promise) {
        if (!(msg instanceof final ByteBuf packet) || packet.readableBytes() > MAX_PACKET_SIZE) {
            this.writeHeld(ctx);
            ctx.write(msg, promise);
            return;
        }

        final int size = packet.readableBytes();
        if (this.held != null && (this.held.readableBytes() + size > MAX_MERGED_SIZE || this.held.maxWritableBytes() < size)) {
            this.writeHeld(ctx);
        }

        if (this.held != null) {
            try {
                this.held.writeBytes(packet);
            } finally {
                packet.release();
            }
            this.join(promise);
        } else if (packet.unwrap() == null && packet.refCnt() == 1 && !packet.isReadOnly()) {
            this.held = packet;
            this.heldPromise = promise;
        } else {
            // something else holds this buffer, so nothing may be written behind it
            ctx.write(packet, promise);
        }
    }

    private void join(final ChannelPromise promise) {
        if (this.joinedPromises == null) {
            if (promise.isVoid() && this.heldPromise.isVoid()) {
                return;
            }

            this.joinedPromises = new ArrayList<>();
            this.joinedPromises.add(this.heldPromise);
        }

        // void promises only report a failure to the pipeline, which one of them does for all
        if (!promise.isVoid() || !this.joinedPromises.contains(promise)) {
            this.joinedPromises.add(promise);
        }
    }

    private void writeHeld(final ChannelHandlerContext ctx) {
        if (this.held == null) {
            return;
        }

        final ByteBuf merged = this.held;
        final ChannelPromise promise = this.heldPromise;
        final List<ChannelPromise> joined = this.joinedPromises;
        this.held = null;
        this.heldPromise = null;
        this.joinedPromises = null;

        if (joined == null) {
            ctx.write(merged, promise);
            return;
        }

        ctx.write(merged).addListener(future -> {
            for (final ChannelPromise written : joined) {
                if (future.isSuccess()) {
                    written.trySuccess();
                } else {
                    written.tryFailure(future.cause());
                }
            }
        });
    }

    @Override
    public void flush(final ChannelHandlerContext ctx) {
        this.writeHeld(ctx);
        ctx.flush();
    }

    @Override
    public void disconnect(final ChannelHandlerContext ctx, final ChannelPromise promise) {
        this.writeHeld(ctx);
        ctx.disconnect(promise);
    }

    @Override
    public void close(final ChannelHandlerContext ctx, final ChannelPromise promise) {
        this.writeHeld(ctx);
        ctx.close(promise);
    }

    @Override
    public void deregister(final ChannelHandlerContext ctx, final ChannelPromise promise) {
        this.writeHeld(ctx);
        ctx.deregister(promise);
    }

    @Override
    public void handlerRemoved(final ChannelHandlerContext ctx) {
        this.writeHeld(ctx);
    }
}
