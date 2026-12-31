package io.canvasmc.canvas.network;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandler;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.CompressionEncoder;
import net.minecraft.network.PacketEncoder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.Varint21LengthFieldPrepender;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.DiscardedPayload;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.resources.Identifier;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that every connection gets the bytes it would have got had it written the packet itself.
 */
@Normal
public class PacketFrameTest {
    private static EmbeddedChannel channel(final int threshold, final ChannelHandler... foreign) {
        final List<ChannelHandler> handlers = new ArrayList<>(List.of(new Varint21LengthFieldPrepender()));
        if (threshold >= 0) {
            handlers.add(new CompressionEncoder(threshold));
        }
        handlers.addAll(List.of(foreign));
        handlers.add(new PacketEncoder<ClientGamePacketListener>(GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(RegistryAccess.EMPTY))));
        return new EmbeddedChannel(handlers.toArray(ChannelHandler[]::new));
    }

    private static Packet<?> packet(final int size) {
        final byte[] payload = new byte[size];
        for (int index = 0; index < size; ++index) {
            payload[index] = (byte) (index * index >>> 5);
        }
        return new ClientboundCustomPayloadPacket(new DiscardedPayload(Identifier.fromNamespaceAndPath("canvas", "test"), payload));
    }

    private static String sent(final EmbeddedChannel channel) {
        channel.flushOutbound();
        final ByteBuf all = Unpooled.buffer();
        for (ByteBuf part = channel.readOutbound(); part != null; part = channel.readOutbound()) {
            all.writeBytes(part);
            part.release();
        }
        return ByteBufUtil.hexDump(all);
    }

    private static boolean write(final PacketFrame frame, final EmbeddedChannel channel, final int threshold) {
        return frame.write(BroadcastWriter.Route.of(channel.pipeline(), threshold));
    }

    @ParameterizedTest
    @CsvSource({"-1,20", "-1,40000", "256,20", "256,255", "256,3000", "256,300000", "0,1"})
    public void writesWhatTheConnectionWouldHave(final int threshold, final int size) {
        final Packet<?> packet = packet(size);
        final EmbeddedChannel ordinary = channel(threshold);
        ordinary.write(packet);
        final String expected = sent(ordinary);

        final PacketFrame frame = new PacketFrame(packet);
        final EmbeddedChannel first = channel(threshold);
        assertFalse(write(frame, first, threshold), "kept for a packet that may be sent once");
        assertEquals("", sent(first));
        for (int receiver = 0; receiver < 3; ++receiver) {
            final EmbeddedChannel channel = channel(threshold);
            assertTrue(write(frame, channel, threshold));
            assertEquals(expected, sent(channel));
        }
    }

    @Test
    public void leavesAPacketToAnyoneWhoSeesItDifferently() {
        final Packet<?> packet = packet(600);
        final PacketFrame frame = new PacketFrame(packet);
        assertFalse(write(frame, channel(256), 256));
        assertTrue(write(frame, channel(256), 256));

        final EmbeddedChannel watched = channel(256, new ChannelDuplexHandler());
        assertFalse(write(frame, watched, 256));
        assertFalse(write(frame, channel(512), 512));
        assertEquals("", sent(watched));
        assertTrue(write(frame, channel(256), 256));
    }

    @Test
    public void leavesAPacketThatCannotBeWritten() {
        final Packet<?> packet = packet(9_000_000);
        final PacketFrame frame = new PacketFrame(packet);
        for (int attempt = 0; attempt < 4; ++attempt) {
            final EmbeddedChannel channel = channel(256);
            assertFalse(write(frame, channel, 256));
            assertEquals("", sent(channel));
        }
    }
}
