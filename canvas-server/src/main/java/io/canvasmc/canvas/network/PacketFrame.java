package io.canvasmc.canvas.network;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.EncoderException;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import net.minecraft.network.CompressionEncoder;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.PacketEncoder;
import net.minecraft.network.VarInt;
import net.minecraft.network.Varint21LengthFieldPrepender;
import net.minecraft.network.protocol.Packet;
import net.minecraft.util.profiling.jfr.JvmProfiler;
import org.jspecify.annotations.Nullable;

/**
 * The bytes of a packet that is sent to many, compressed and with their length in front. The second connection to write the
 * packet leaves them here for the ones after it to copy, so a packet for only one costs nothing more.
 *
 * @implNote Where the bytes would not be the same, or a plugin's handler wants to see the packet, the packet takes the
 *     ordinary way through the pipeline.
 */
public final class PacketFrame {
    private static final Bytes SENT_ONCE = new Bytes(0, 0, new byte[0]);
    private static final Bytes BEING_WRITTEN = new Bytes(0, 0, new byte[0]);
    private static final VarHandle BYTES;

    static {
        try {
            BYTES = MethodHandles.lookup().findVarHandle(PacketFrame.class, "bytes", Bytes.class);
        } catch (final ReflectiveOperationException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    private final Packet<?> packet;
    private volatile @Nullable Bytes bytes;

    public PacketFrame(final Packet<?> packet) {
        this.packet = packet;
    }

    /**
     * Gets if the bytes are the packet's
     *
     * @param packet
     *     the packet
     *
     * @return {@code true} if they are, {@code false} if they are those of another with the same content
     */
    public boolean isOf(final Packet<?> packet) {
        return this.packet == packet;
    }

    /**
     * Writes the packet without a flush, on the channel's event loop
     *
     * @param route
     *     where the channel takes the bytes
     *
     * @return {@code true} if it was written, {@code false} if it has to take the ordinary way
     */
    public boolean write(final BroadcastWriter.Route route) {
        if (!route.framed()) {
            return false;
        }

        final ChannelHandlerContext context = route.context();
        Bytes bytes = this.bytes;
        if (bytes == null) {
            BYTES.compareAndSet(this, null, SENT_ONCE);
            return false;
        }

        if (bytes == SENT_ONCE && BYTES.compareAndSet(this, SENT_ONCE, BEING_WRITTEN)) {
            Bytes written = SENT_ONCE;
            try {
                written = this.encode(route);
            } catch (final Exception exception) {
                return false; // left to the ordinary way, which knows what to do with a packet that can't be written
            } finally {
                this.bytes = written;
            }
            bytes = written;
        } else if (bytes == SENT_ONCE || bytes == BEING_WRITTEN || bytes.threshold != route.threshold()) {
            return false;
        } else {
            JvmProfiler.INSTANCE.onPacketSent(ConnectionProtocol.PLAY, this.packet.type(), context.channel().remoteAddress(), bytes.size);
        }

        // a buffer of its own, as encryption works in place
        context.write(context.alloc().directBuffer(bytes.frame.length).writeBytes(bytes.frame), context.voidPromise());
        return true;
    }

    private Bytes encode(final BroadcastWriter.Route route) throws Exception {
        final ChannelHandlerContext context = route.context();
        final ByteBuf body = context.alloc().directBuffer();
        ByteBuf compressed = body;
        try {
            context.pipeline().get(PacketEncoder.class).canvas$encode(context, this.packet, body);
            final int size = body.readableBytes();
            if (route.threshold() >= 0) {
                compressed = context.pipeline().get(CompressionEncoder.class).canvas$encode(context, body);
            }

            final int length = compressed.readableBytes();
            final int header = VarInt.getByteSize(length);
            if (header > Varint21LengthFieldPrepender.MAX_VARINT21_BYTES) {
                throw new EncoderException("Packet too large: size " + length);
            }

            final byte[] frame = new byte[header + length];
            for (int index = 0, left = length; index < header; ++index, left >>>= 7) {
                frame[index] = (byte) (index == header - 1 ? left : left & 0x7F | 0x80);
            }
            compressed.readBytes(frame, header, length);
            return new Bytes(route.threshold(), size, frame);
        } finally {
            body.release();
            if (compressed != body) {
                compressed.release();
            }
        }
    }

    private record Bytes(int threshold, int size, byte[] frame) {
    }
}
