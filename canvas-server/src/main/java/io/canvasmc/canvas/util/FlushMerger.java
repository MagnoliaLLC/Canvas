package io.canvasmc.canvas.util;

import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import io.netty.channel.EventLoop;
import io.netty.util.concurrent.FastThreadLocal;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Turns the flushes of a channel that come close together into one, which costs a call into the kernel each. One that comes
 * while the channel is read from waits for the end of that, any other for what its event loop has left to do.
 *
 * @implNote All channels of an event loop wait for the same task. What waits is flushed early once too many did, before the
 *     channel closes, and when it takes no more.
 */
public final class FlushMerger extends ChannelDuplexHandler {
    private static final int MOST_HELD = 256;
    private static final FastThreadLocal<@Nullable Waiting> WAITING = new FastThreadLocal<>();

    private @Nullable ChannelHandlerContext context;
    private int held;
    private boolean reading;
    private boolean waits;

    @Override
    public void handlerAdded(final ChannelHandlerContext ctx) {
        this.context = ctx;
    }

    @Override
    public void flush(final ChannelHandlerContext ctx) {
        if (++this.held >= MOST_HELD) {
            this.flushHeld();
        } else if (!this.reading && !this.waits) {
            this.waits = true;
            Waiting.of(ctx.channel().eventLoop()).add(this);
        }
    }

    private void flushHeld() {
        if (this.held > 0) {
            this.held = 0;
            this.context.flush();
        }
    }

    @Override
    public void channelRead(final ChannelHandlerContext ctx, final Object msg) {
        this.reading = true;
        ctx.fireChannelRead(msg);
    }

    @Override
    public void channelReadComplete(final ChannelHandlerContext ctx) {
        this.reading = false;
        this.flushHeld();
        ctx.fireChannelReadComplete();
    }

    @Override
    public void exceptionCaught(final ChannelHandlerContext ctx, final Throwable cause) {
        this.reading = false;
        this.flushHeld();
        ctx.fireExceptionCaught(cause);
    }

    @Override
    public void channelWritabilityChanged(final ChannelHandlerContext ctx) {
        if (!ctx.channel().isWritable()) {
            this.flushHeld();
        }
        ctx.fireChannelWritabilityChanged();
    }

    @Override
    public void disconnect(final ChannelHandlerContext ctx, final ChannelPromise promise) {
        this.reading = false;
        this.flushHeld();
        ctx.disconnect(promise);
    }

    @Override
    public void close(final ChannelHandlerContext ctx, final ChannelPromise promise) {
        this.reading = false;
        this.flushHeld();
        ctx.close(promise);
    }

    @Override
    public void handlerRemoved(final ChannelHandlerContext ctx) {
        this.flushHeld();
    }

    /**
     * The channels of one event loop with something to flush once it did everything else
     */
    private static final class Waiting implements Runnable {
        private final EventLoop eventLoop;
        private List<FlushMerger> channels = new ArrayList<>();
        private List<FlushMerger> flushed = new ArrayList<>();

        private Waiting(final EventLoop eventLoop) {
            this.eventLoop = eventLoop;
        }

        private static Waiting of(final EventLoop eventLoop) {
            final Waiting waiting = WAITING.get();
            if (waiting != null && waiting.eventLoop == eventLoop) {
                return waiting;
            }

            final Waiting first = new Waiting(eventLoop);
            WAITING.set(first);
            return first;
        }

        private void add(final FlushMerger channel) {
            this.channels.add(channel);
            if (this.channels.size() == 1) {
                this.eventLoop.execute(this);
            }
        }

        @Override
        public void run() {
            // a flush may lead to others, which wait for the next time
            final List<FlushMerger> channels = this.channels;
            this.channels = this.flushed;
            this.flushed = channels;
            for (final FlushMerger channel : channels) {
                channel.waits = false;
                if (!channel.reading) {
                    channel.flushHeld();
                }
            }
            channels.clear();
        }
    }
}
