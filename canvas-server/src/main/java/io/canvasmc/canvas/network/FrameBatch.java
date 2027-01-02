package io.canvasmc.canvas.network;

import io.canvasmc.amethyst.monitor.NetworkModule;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import io.netty.handler.codec.EncoderException;
import io.netty.util.concurrent.FastThreadLocal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import net.minecraft.network.PacketEncoder;
import net.minecraft.network.VarInt;
import net.minecraft.network.Varint21LengthFieldPrepender;
import net.minecraft.network.protocol.BundlePacket;
import net.minecraft.network.protocol.Packet;
import org.jspecify.annotations.Nullable;

/**
 * Packets that are written to one channel in a row. Each is encoded, compressed and given its length right behind the one
 * before it, and all of them enter the pipeline as one buffer, where their frames would have left it one by one.
 *
 * @implNote There is one per event loop. It is written before anything else is written to a channel and before the event loop
 *     goes on to its next task, so nothing can overtake what is in it.
 */
public final class FrameBatch {
    private static final FastThreadLocal<FrameBatch> LOCAL = new FastThreadLocal<>() {
        @Override
        protected FrameBatch initialValue() {
            return new FrameBatch();
        }
    };

    private static final int USUAL_HEADER_BYTES = 2; // a length of one byte and the mark that the packet isn't compressed
    private static final int INITIAL_BYTES = 1 << 12;
    private static final int MOST_BYTES = 1 << 16; // to be written together
    private static final int MOST_BYTES_KEPT = 1 << 18; // of the buffer once a large packet was in it
    private static final int REPEATED = 64; // a power of two
    private static final int MOST_REPEATED_BYTES = 1 << 12;

    private final @Nullable Repeated[] repeated = new Repeated[REPEATED];
    private ByteBuf frames = Unpooled.buffer(INITIAL_BYTES);
    private BroadcastWriter.@Nullable Route route;
    private @Nullable List<ChannelFutureListener> listeners;
    private boolean unheard; // if one of the packets has nobody to tell when it can't be written
    private boolean gathers;

    private FrameBatch() {
    }

    /**
     * Gets the event loop's own
     *
     * @return the batch
     */
    public static FrameBatch local() {
        return LOCAL.get();
    }

    /**
     * Gathers what is added until {@link #end(boolean)}
     *
     * @return {@code true} if it wasn't gathered before, which is to be passed to the end
     */
    public boolean start() {
        final boolean starts = !this.gathers;
        this.gathers = true;
        return starts;
    }

    /**
     * Writes what was gathered, if that is not up to somebody further out
     *
     * @param started
     *     what the start returned
     */
    public void end(final boolean started) {
        if (started) {
            this.gathers = false;
            this.write();
        }
    }

    /**
     * Gets if something was added that isn't written yet
     *
     * @return {@code true} if nothing was, {@code false} otherwise
     */
    public boolean isEmpty() {
        return this.frames.writerIndex() == 0;
    }

    /**
     * Adds a packet, and writes it if nothing gathers
     *
     * @param route
     *     where the channel takes the bytes
     * @param packet
     *     the packet
     * @param listener
     *     told once the packet is written
     *
     * @return {@code true} if it was added, {@code false} if it has to take the ordinary way
     */
    public boolean add(final BroadcastWriter.Route route, final Packet<?> packet, final @Nullable ChannelFutureListener listener) {
        if (!route.framed() || packet.isTerminal() || packet.hasFinishListener() || NetworkModule.active() != null) {
            return false;
        }

        this.follow(route);
        final int start = this.frames.writerIndex();
        try {
            if (packet instanceof final BundlePacket<?> bundle) {
                final Iterable<?> packets = bundle.subPackets();
                if (packets instanceof final SharedPairing pairing && pairing.isRepeated()) {
                    this.encodeShared(route, bundle, pairing);
                } else {
                    route.unpacker().canvas$unpack(packet, unpacked -> this.encode(route, unpacked));
                }
            } else {
                this.encode(route, packet);
            }
        } catch (final Exception exception) {
            // left to the ordinary way, which knows what to do with a packet that can't be written
            this.frames.setIndex(0, start);
            return false;
        }

        if (listener == null) {
            this.unheard = true;
        } else {
            this.listeners = this.listeners == null ? new ArrayList<>() : this.listeners;
            this.listeners.add(listener);
        }
        if (!this.gathers || this.frames.writerIndex() > MOST_BYTES) {
            this.write();
        }
        return true;
    }

    /**
     * Adds frames that are written already
     *
     * @param route
     *     where the channel takes the bytes
     * @param bytes
     *     what they are in
     * @param runs
     *     where each run of them starts and ends
     * @param length
     *     how much of the runs is filled
     */
    void add(final BroadcastWriter.Route route, final byte[] bytes, final int[] runs, final int length) {
        this.follow(route);
        for (int run = 0; run < length; run += 2) {
            this.frames.writeBytes(bytes, runs[run], runs[run + 1] - runs[run]);
        }
        this.unheard = true;
        if (!this.gathers || this.frames.writerIndex() > MOST_BYTES) {
            this.write();
        }
    }

    /**
     * Adds what was announced, and writes it if nothing gathers
     *
     * @param route
     *     where the channel takes the bytes
     * @param line
     *     the line
     *
     * @return {@code true} if it was added, {@code false} if it has to take the ordinary way
     */
    public boolean add(final BroadcastWriter.Route route, final Announcements.Line line) {
        if (!route.framed() || NetworkModule.active() != null) {
            return false;
        }

        this.follow(route);
        final Locale locale = PacketEncoder.canvas$locale(route.encoder());
        final byte[] frame = line.frame(route.threshold(), locale);
        if (frame != null) {
            this.frames.writeBytes(frame);
        } else {
            final int start = this.frames.writerIndex();
            try {
                this.encodeAnew(route, line.packet());
            } catch (final Exception exception) {
                this.frames.setIndex(0, start);
                return false;
            }
            final int offset = this.frames.arrayOffset();
            line.keep(route.threshold(), locale, Arrays.copyOfRange(this.frames.array(), offset + start, offset + this.frames.writerIndex()));
        }

        this.unheard = true;
        if (!this.gathers || this.frames.writerIndex() > MOST_BYTES) {
            this.write();
        }
        return true;
    }

    private void follow(final BroadcastWriter.Route route) {
        if (this.route != route) {
            this.write();
            this.route = route;
        }
    }

    /**
     * Writes everything added so far, without a flush
     */
    public void write() {
        final int size = this.frames.writerIndex();
        if (size == 0) {
            return;
        }

        // before anything can fail, as the next packet written on this event loop starts from here
        final ByteBuf frames = this.frames;
        final ChannelHandlerContext context = this.route.context();
        final List<ChannelFutureListener> listeners = this.listeners;
        final boolean unheard = this.unheard;
        this.listeners = null;
        this.unheard = false;
        frames.clear();
        if (frames.capacity() > MOST_BYTES_KEPT) {
            this.frames = Unpooled.buffer(INITIAL_BYTES);
        }

        ChannelPromise promise = context.voidPromise();
        if (listeners != null) {
            promise = context.newPromise();
            for (final ChannelFutureListener listener : listeners) {
                promise.addListener(listener);
            }
            if (unheard) {
                promise.addListener(ChannelFutureListener.FIRE_EXCEPTION_ON_FAILURE);
            }
        }
        // a buffer of its own, as encryption works in place
        context.write(context.alloc().directBuffer(size).writeBytes(frames.array(), frames.arrayOffset(), size), promise);
    }

    private void encode(final BroadcastWriter.Route route, final Packet<?> packet) {
        final Object content = packet.canvas$content();
        if (content == null) {
            this.encodeAnew(route, packet);
            return;
        }

        final Locale locale = PacketEncoder.canvas$locale(route.encoder());
        final int index = System.identityHashCode(content) & REPEATED - 1;
        final Repeated last = this.repeated[index];
        if (last == null || last.content != content || last.threshold != route.threshold() || !Objects.equals(last.locale, locale)) {
            this.repeated[index] = new Repeated(content, route.threshold(), locale);
            this.encodeAnew(route, packet);
        } else if (last.frame == null) {
            final int start = this.frames.writerIndex();
            this.encodeAnew(route, packet);
            if (this.frames.writerIndex() - start <= MOST_REPEATED_BYTES) {
                final int offset = this.frames.arrayOffset();
                last.frame = Arrays.copyOfRange(this.frames.array(), offset + start, offset + this.frames.writerIndex());
            }
        } else {
            this.frames.writeBytes(last.frame);
        }
    }

    private void encodeShared(final BroadcastWriter.Route route, final BundlePacket<?> bundle, final SharedPairing pairing) {
        final Locale locale = PacketEncoder.canvas$locale(route.encoder());
        final byte[] frame = pairing.frame(route.threshold(), locale);
        if (frame != null) {
            this.frames.writeBytes(frame);
            return;
        }

        final int start = this.frames.writerIndex();
        route.unpacker().canvas$unpack(bundle, unpacked -> this.encodeAnew(route, unpacked));
        final int offset = this.frames.arrayOffset();
        pairing.keep(route.threshold(), locale, Arrays.copyOfRange(this.frames.array(), offset + start, offset + this.frames.writerIndex()));
    }

    private void encodeAnew(final BroadcastWriter.Route route, final Packet<?> packet) {
        final ByteBuf frames = this.frames;
        final int threshold = route.threshold();
        final int start = frames.writerIndex();
        final int body = start + USUAL_HEADER_BYTES;
        frames.ensureWritable(USUAL_HEADER_BYTES);
        frames.setIndex(body, body);
        try {
            ((PacketEncoder<?>) route.encoder().handler()).canvas$encode(route.encoder(), packet, frames);
            final int size = frames.readableBytes();
            if (threshold >= 0 && size >= threshold) {
                this.compress(route, start);
                return;
            }

            final int length = threshold >= 0 ? size + 1 : size;
            final int header = headerBytes(length) + length - size;
            if (header != USUAL_HEADER_BYTES) {
                frames.ensureWritable(header);
                final byte[] array = frames.array();
                System.arraycopy(array, frames.arrayOffset() + body, array, frames.arrayOffset() + start + header, size);
            }
            frames.setIndex(0, start);
            VarInt.write(frames, length);
            if (threshold >= 0) {
                frames.writeByte(0);
            }
            frames.writerIndex(start + header + size);
        } catch (final Exception exception) {
            throw exception instanceof final RuntimeException runtime ? runtime : new EncoderException(exception);
        } finally {
            frames.readerIndex(0);
        }
    }

    private void compress(final BroadcastWriter.Route route, final int start) throws Exception {
        final ByteBuf compressed = route.compressor().canvas$encode(route.context(), this.frames);
        try {
            final int length = compressed.readableBytes();
            headerBytes(length);
            this.frames.setIndex(0, start);
            VarInt.write(this.frames, length);
            this.frames.writeBytes(compressed);
        } finally {
            compressed.release();
        }
    }

    private static int headerBytes(final int length) {
        final int header = VarInt.getByteSize(length);
        if (header > Varint21LengthFieldPrepender.MAX_VARINT21_BYTES) {
            throw new EncoderException("Packet too large: size " + length);
        }
        return header;
    }

    /**
     * The frame of what was written more than once, for the next to be written it.
     */
    private static final class Repeated {
        private final Object content;
        private final int threshold;
        private final @Nullable Locale locale;
        private byte @Nullable [] frame;

        private Repeated(final Object content, final int threshold, final @Nullable Locale locale) {
            this.content = content;
            this.threshold = threshold;
            this.locale = locale;
        }
    }
}
