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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.network.CompressionEncoder;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.PacketBundleUnpacker;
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

    // those of the server's handlers seen so far, looked through as they are few
    private static final int MOST_HANDLERS = 16;
    private static volatile Class<?>[] serverHandlers = new Class<?>[0];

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
        final UnsentWrites unsent = route.framed ? UnsentWrites.ofSlow(range.connection, route.context) : null;

        final FrameBatch batch = FrameBatch.local();
        int written = 0;
        for (int from = range.from; from < to; from = (from | BroadcastLog.BLOCK - 1) + 1) {
            final int block = from & -BroadcastLog.BLOCK;
            for (long left = pages.received(range.slot, from, Math.min(to, block + BroadcastLog.BLOCK)); left != 0L; left &= left - 1L) {
                final int entry = block + Long.numberOfTrailingZeros(left);
                final int start = entry == 0 ? 0 : ends[entry - 1];
                final int end = ends[entry];
                ++written;
                if (end == start || route.context == null) {
                    this.gatherRuns(batch, route, bytes);
                    writer.accept(packets[entry]);
                } else {
                    if (profiles) {
                        JvmProfiler.INSTANCE.onPacketSent(ConnectionProtocol.PLAY, packets[entry].type(), route.context.channel().remoteAddress(), end - bodyStart(bytes, start, pages.threshold));
                    }
                    if (unsent != null) {
                        batch.write();
                        unsent.keep(bytes, ends, entry);
                    } else if (route.framed) {
                        this.addRun(start, end);
                    } else {
                        writeBody(route.context, bytes, bodyStart(bytes, start, pages.threshold), end);
                    }
                }
            }
        }

        if (batch.isEmpty()) {
            this.writeRuns(route.context, bytes);
        } else {
            this.gatherRuns(batch, route, bytes);
        }
        return written;
    }

    /**
     * Writes packets that were kept for a slow client
     *
     * @param packets
     *     the packets
     * @param context
     *     the handler in front of which they enter
     */
    static void write(final UnsentWrites.Packets packets, final ChannelHandlerContext context) {
        LOCAL.get().writeKept(packets, context);
    }

    private void writeKept(final UnsentWrites.Packets packets, final ChannelHandlerContext context) {
        final int[] ends = packets.ends();
        for (int block = 0; block < packets.blocks(); ++block) {
            for (long left = packets.kept(block); left != 0L; left &= left - 1L) {
                final int entry = packets.firstEntry() + block * BroadcastLog.BLOCK + Long.numberOfTrailingZeros(left);
                this.addRun(entry == 0 ? 0 : ends[entry - 1], ends[entry]);
            }
        }
        this.writeRuns(context, packets.bytes());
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

    // with the packets written between them
    private void gatherRuns(final FrameBatch batch, final Route route, final byte[] bytes) {
        final int length = this.runLength;
        if (length != 0) {
            this.runLength = 0;
            this.runBytes = 0;
            batch.add(route, bytes, this.runs, length);
        }
    }

    private void writeRuns(final @Nullable ChannelHandlerContext context, final byte[] bytes) {
        final int length = this.runLength;
        final int size = this.runBytes;
        if (length == 0) {
            return;
        }

        // before anything can fail, as the next range written on this event loop starts from here
        this.runLength = 0;
        this.runBytes = 0;

        // a buffer of its own, as encryption works in place
        final ByteBuf buffer = context.alloc().directBuffer(size);
        for (int run = 0; run < length; run += 2) {
            buffer.writeBytes(bytes, this.runs[run], this.runs[run + 1] - this.runs[run]);
        }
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

    private static boolean isServers(final Class<?> handler) {
        for (final Class<?> known : serverHandlers) {
            if (known == handler) {
                return true;
            }
        }
        if (!ServerClasses.owns(handler)) {
            return false;
        }

        synchronized (BroadcastWriter.class) {
            final Class<?>[] known = serverHandlers;
            if (known.length < MOST_HANDLERS && handler.getClassLoader() == BroadcastWriter.class.getClassLoader() && !Arrays.asList(known).contains(handler)) {
                final Class<?>[] more = Arrays.copyOf(known, known.length + 1);
                more[known.length] = handler;
                serverHandlers = more;
            }
        }
        return true;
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
     * @param passed
     *     the handlers of the pipeline when the route was found
     * @param unpacker
     *     the one of them that unpacks bundles
     * @param encoder
     *     the one of them that encodes
     * @param compressor
     *     the one of them that compresses
     */
    public record Route(
        int threshold, @Nullable ChannelHandlerContext context, boolean framed, ChannelHandlerContext[] passed,
        @Nullable PacketBundleUnpacker unpacker, @Nullable ChannelHandlerContext encoder, @Nullable CompressionEncoder compressor
    ) {
        /**
         * Gets if the pipeline has the handlers it had when the route was found, which is all the route depends on
         *
         * @param pipeline
         *     the pipeline
         *
         * @return {@code true} if it does, {@code false} if the route is to be found again
         */
        public boolean leadsThrough(final ChannelPipeline pipeline) {
            ChannelHandlerContext context = pipeline.firstContext();
            for (final ChannelHandlerContext passed : this.passed) {
                if (context != passed) {
                    return false;
                }
                context = nextOf(context);
            }
            return (context == null || nextOf(context) == null) && (this.compressor == null || this.compressor.getThreshold() == this.threshold);
        }

        /**
         * Creates a route that leads nowhere, for connections whose packets all have to be written as packets
         *
         * @param threshold
         *     the size connections compress from
         *
         * @return the route
         */
        public static Route none(final int threshold) {
            return new Route(threshold, null, false, new ChannelHandlerContext[0], null, null, null);
        }

        /**
         * Finds the route through the pipeline as it is now
         *
         * @param pipeline
         *     the pipeline
         * @param threshold
         *     the size connections compress from, which the bytes are written for
         *
         * @return the route
         */
        public static Route of(final ChannelPipeline pipeline, final int threshold) {
            ChannelHandlerContext prepender = null;
            PacketBundleUnpacker unpacker = null;
            CompressionEncoder compressor = null;
            ChannelHandlerContext encoder = null;
            boolean foreign = false;
            boolean foreignBehindEncoder = false;
            final List<ChannelHandlerContext> passed = new ArrayList<>();
            for (ChannelHandlerContext context = pipeline.firstContext(), next; context != null && (next = nextOf(context)) != null; context = next) {
                passed.add(context);
                final ChannelHandler handler = context.handler();
                if (handler.getClass() == Varint21LengthFieldPrepender.class) {
                    prepender = context;
                } else if (handler.getClass() == CompressionEncoder.class) {
                    compressor = (CompressionEncoder) handler;
                } else if (handler.getClass() == PacketEncoder.class) {
                    encoder = context;
                    foreignBehindEncoder = foreign;
                    foreign = false;
                } else if (handler.getClass() == PacketBundleUnpacker.class) {
                    unpacker = (PacketBundleUnpacker) handler;
                } else if (prepender != null && handler instanceof ChannelOutboundHandler && !isServers(handler.getClass())) {
                    foreign = true;
                }
            }

            if (foreign || prepender == null || encoder == null || ((PacketEncoder<?>) encoder.handler()).canvas$protocol() != ConnectionProtocol.PLAY) {
                return new Route(threshold, null, false, passed.toArray(new ChannelHandlerContext[0]), unpacker, encoder, compressor);
            }

            final boolean sameFrames = threshold >= 0 ? compressor != null && compressor.getThreshold() == threshold : compressor == null;
            final boolean framed = !foreignBehindEncoder && sameFrames;
            return new Route(threshold, framed ? prepender : encoder, framed, passed.toArray(new ChannelHandlerContext[0]), unpacker, encoder, compressor);
        }
    }
}
