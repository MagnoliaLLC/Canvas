package io.canvasmc.canvas.network;

import ca.spottedleaf.concurrentutil.util.ConcurrentUtil;
import io.canvasmc.canvas.util.ServerClasses;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandler;
import io.netty.channel.ChannelPipeline;
import io.netty.util.concurrent.FastThreadLocal;
import java.lang.invoke.VarHandle;
import java.util.Arrays;
import java.util.function.Consumer;
import net.minecraft.network.CompressionEncoder;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.PacketEncoder;
import net.minecraft.network.Varint21LengthFieldPrepender;
import net.minecraft.network.protocol.Packet;
import net.minecraft.util.profiling.jfr.JfrProfiler;
import net.minecraft.util.profiling.jfr.JvmProfiler;
import net.minecraft.util.profiling.jfr.event.NetworkSummaryEvent;
import net.minecraft.util.profiling.jfr.event.PacketSentEvent;
import org.jspecify.annotations.Nullable;

/**
 * Writes what a {@link BroadcastLog.Range} holds for its player to the player's channel, on the channel's event loop.
 *
 * @implNote The bytes skip the handlers that would only have made the same bytes again. A handler that isn't the server's own
 *     still gets every packet in the form it would have had there: the packet itself in front of the encoder, the packet's
 *     bytes behind it.
 */
public final class BroadcastWriter {
    private static final FastThreadLocal<BroadcastWriter> LOCAL = new FastThreadLocal<>() {
        @Override
        protected BroadcastWriter initialValue() {
            return new BroadcastWriter();
        }
    };

    // the pipeline's own iterator copies all of it first
    private static final VarHandle NEXT_CONTEXT = ConcurrentUtil.getVarHandle(contextType(), "next", contextType());

    private int[] runs = new int[128];
    private int runLength;
    private int runBytes;

    private BroadcastWriter() {
    }

    /**
     * Writes the packets in the range that are for its player, without a flush
     *
     * @param range
     *     the range
     * @param route
     *     where the player's channel takes the bytes
     * @param writer
     *     writes a packet the ordinary way
     *
     * @return the number of packets
     */
    public static int write(final BroadcastLog.Range range, final Route route, final Consumer<Packet<?>> writer) {
        return LOCAL.get().writePackets(range, route, writer);
    }

    private int writePackets(final BroadcastLog.Range range, final Route route, final Consumer<Packet<?>> writer) {
        final BroadcastLog.Pages pages = range.pages;
        final int to = range.end();
        final int[] ends = pages.ends;
        final byte[] bytes = pages.bytes;
        final Packet<?>[] packets = pages.packets;
        final boolean profiles = JvmProfiler.INSTANCE instanceof JfrProfiler && (PacketSentEvent.TYPE.isEnabled() || NetworkSummaryEvent.TYPE.isEnabled());

        int written = 0;
        for (int from = range.from; from < to; from = (from | BroadcastLog.BLOCK - 1) + 1) {
            final int block = from & -BroadcastLog.BLOCK;
            for (long left = pages.received(range.slot, from, Math.min(to, block + BroadcastLog.BLOCK)); left != 0L; left &= left - 1L) {
                final int entry = block + Long.numberOfTrailingZeros(left);
                final int start = entry == 0 ? 0 : ends[entry - 1];
                final int end = ends[entry];
                ++written;
                if (end == start || route.context == null) {
                    this.writeRuns(route.context, bytes);
                    writer.accept(packets[entry]);
                } else {
                    if (profiles) {
                        JvmProfiler.INSTANCE.onPacketSent(ConnectionProtocol.PLAY, packets[entry].type(), route.context.channel().remoteAddress(), end - bodyStart(bytes, start, pages.threshold));
                    }
                    if (route.framed) {
                        this.addRun(start, end);
                    } else {
                        writeBody(route.context, bytes, bodyStart(bytes, start, pages.threshold), end);
                    }
                }
            }
        }

        this.writeRuns(route.context, bytes);
        return written;
    }

    private void addRun(final int start, final int end) {
        this.runBytes += end - start;
        if (this.runLength > 0 && this.runs[this.runLength - 1] == start) {
            this.runs[this.runLength - 1] = end;
            return;
        }

        if (this.runLength == this.runs.length) {
            this.runs = Arrays.copyOf(this.runs, this.runLength << 1);
        }
        this.runs[this.runLength++] = start;
        this.runs[this.runLength++] = end;
    }

    private void writeRuns(final @Nullable ChannelHandlerContext context, final byte[] bytes) {
        if (this.runLength == 0) {
            return;
        }

        // a buffer of its own, as encryption works in place
        final ByteBuf buffer = context.alloc().directBuffer(this.runBytes);
        for (int run = 0; run < this.runLength; run += 2) {
            buffer.writeBytes(bytes, this.runs[run], this.runs[run + 1] - this.runs[run]);
        }

        this.runLength = 0;
        this.runBytes = 0;
        context.write(buffer, context.voidPromise());
    }

    private static int bodyStart(final byte[] bytes, final int start, final int threshold) {
        int index = start;
        while (bytes[index++] < 0) {
            // still the length
        }

        // where connections compress, a zero tells that the packet isn't
        return threshold >= 0 ? index + 1 : index;
    }

    private static void writeBody(final ChannelHandlerContext context, final byte[] bytes, final int start, final int end) {
        final int headroom = Varint21LengthFieldPrepender.MAX_VARINT21_BYTES;
        final ByteBuf buffer = context.alloc().directBuffer(headroom + end - start).setIndex(headroom, headroom);
        context.write(buffer.writeBytes(bytes, start, end - start), context.voidPromise());
    }

    private static Class<?> contextType() {
        try {
            return Class.forName("io.netty.channel.AbstractChannelHandlerContext");
        } catch (final ClassNotFoundException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    // none behind the pipeline's tail, which isn't a handler of anybody's
    private static @Nullable ChannelHandlerContext nextOf(final ChannelHandlerContext context) {
        return (ChannelHandlerContext) NEXT_CONTEXT.getVolatile(context);
    }

    /**
     * Where the bytes enter the pipeline: behind the prepender, behind the encoder, or not at all.
     *
     * @param threshold
     *     the size connections compress from, which the bytes were written for
     * @param context
     *     the handler in front of which they enter
     * @param framed
     *     whether they enter with their length
     */
    public record Route(int threshold, @Nullable ChannelHandlerContext context, boolean framed) {
        /**
         * Finds the route through the pipeline as it is now
         *
         * @param pipeline
         *     the pipeline
         * @param range
         *     what is to be written
         *
         * @return the route
         */
        public static Route of(final ChannelPipeline pipeline, final BroadcastLog.Range range) {
            final int threshold = range.pages.threshold;
            ChannelHandlerContext prepender = null;
            CompressionEncoder compressor = null;
            ChannelHandlerContext encoder = null;
            boolean foreign = false;
            boolean foreignBehindEncoder = false;
            for (ChannelHandlerContext context = pipeline.firstContext(), next; context != null && (next = nextOf(context)) != null; context = next) {
                final ChannelHandler handler = context.handler();
                if (handler.getClass() == Varint21LengthFieldPrepender.class) {
                    prepender = context;
                    foreign = false;
                } else if (handler.getClass() == CompressionEncoder.class) {
                    compressor = (CompressionEncoder) handler;
                } else if (handler.getClass() == PacketEncoder.class) {
                    encoder = context;
                    foreignBehindEncoder = foreign;
                    foreign = false;
                } else if (handler instanceof ChannelOutboundHandler && !ServerClasses.owns(handler.getClass())) {
                    foreign = true;
                }
            }

            if (foreign || prepender == null || encoder == null || ((PacketEncoder<?>) encoder.handler()).canvas$protocol() != ConnectionProtocol.PLAY) {
                return new Route(threshold, null, false);
            }

            final boolean sameFrames = threshold >= 0 ? compressor != null && compressor.getThreshold() == threshold : compressor == null;
            return foreignBehindEncoder || !sameFrames ? new Route(threshold, encoder, false) : new Route(threshold, prepender, true);
        }

        /**
         * Whether the range can take the route
         *
         * @param range
         *     what is to be written
         *
         * @return {@code true} if it can, {@code false} otherwise
         */
        public boolean fits(final BroadcastLog.Range range) {
            return this.threshold == range.pages.threshold;
        }
    }
}
