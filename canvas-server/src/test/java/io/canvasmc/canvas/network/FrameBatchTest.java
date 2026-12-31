package io.canvasmc.canvas.network;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandler;
import io.netty.channel.embedded.EmbeddedChannel;
import io.papermc.paper.adventure.AdventureComponent;
import io.papermc.paper.adventure.PaperAdventure;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.CompressionEncoder;
import net.minecraft.network.PacketBundleUnpacker;
import net.minecraft.network.PacketEncoder;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.Varint21LengthFieldPrepender;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.common.custom.DiscardedPayload;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.resources.Identifier;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that packets written together are the bytes they would have been one by one.
 */
@Normal
public class FrameBatchTest {
    private final FrameBatch batch = FrameBatch.local();

    private static EmbeddedChannel channel(final int threshold, final ChannelHandler... foreign) {
        final ProtocolInfo<ClientGamePacketListener> protocol = GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(RegistryAccess.EMPTY));
        final List<ChannelHandler> handlers = new ArrayList<>(List.of(new Varint21LengthFieldPrepender()));
        if (threshold >= 0) {
            handlers.add(new CompressionEncoder(threshold));
        }
        handlers.addAll(List.of(foreign));
        handlers.add(new PacketEncoder<>(protocol));
        handlers.add(new PacketBundleUnpacker(protocol.bundlerInfo()));
        return new EmbeddedChannel(handlers.toArray(ChannelHandler[]::new));
    }

    private static Packet<? super ClientGamePacketListener> payload(final int size) {
        final byte[] payload = new byte[size];
        for (int index = 0; index < size; ++index) {
            payload[index] = (byte) (index * index >>> 5);
        }
        return new ClientboundCustomPayloadPacket(new DiscardedPayload(Identifier.fromNamespaceAndPath("canvas", "test"), payload));
    }

    private static List<Packet<?>> packets() {
        final List<Packet<?>> packets = new ArrayList<>();
        for (final int size : new int[] {0, 90, 100, 106, 107, 108, 109, 110, 111, 112, 120, 230, 240, 250, 260, 3000, 20000, 40000, 300000, 5}) {
            packets.add(payload(size));
            packets.add(new ClientboundSetHeldSlotPacket(size & 7));
        }
        packets.add(new ClientboundBundlePacket(List.of(new ClientboundKeepAlivePacket(4L), payload(700), new ClientboundKeepAlivePacket(5L))));
        packets.add(new ClientboundKeepAlivePacket(6L));
        return packets;
    }

    private static List<String> sent(final EmbeddedChannel channel) {
        channel.flushOutbound();
        final List<String> all = new ArrayList<>();
        for (ByteBuf part = channel.readOutbound(); part != null; part = channel.readOutbound()) {
            all.add(ByteBufUtil.hexDump(part));
            part.release();
        }
        return all;
    }

    private static Packet<?> chat(final Component content) {
        return new ClientboundSystemChatPacket(new AdventureComponent(content), false);
    }

    private static BroadcastWriter.Route route(final EmbeddedChannel channel, final int threshold) {
        return BroadcastWriter.Route.of(channel.pipeline(), threshold);
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 64, 256})
    public void writesWhatTheConnectionWouldHave(final int threshold) {
        final EmbeddedChannel ordinary = channel(threshold);
        final EmbeddedChannel together = channel(threshold);
        final BroadcastWriter.Route route = route(together, threshold);
        final boolean started = this.batch.start();
        for (final Packet<?> packet : packets()) {
            ordinary.write(packet);
            assertTrue(this.batch.add(route, packet, null));
        }
        this.batch.end(started);
        assertTrue(this.batch.isEmpty());

        final List<String> buffers = sent(together);
        assertEquals(String.join("", sent(ordinary)), String.join("", buffers));
        assertTrue(buffers.size() < 10, "written in " + buffers.size() + " buffers");
    }

    @Test
    public void writesRightAwayIfNothingGathers() {
        final EmbeddedChannel channel = channel(256);
        assertTrue(this.batch.add(route(channel, 256), new ClientboundKeepAlivePacket(1L), null));
        assertTrue(this.batch.isEmpty());
        assertEquals(1, sent(channel).size());
    }

    @Test
    public void keepsConnectionsApart() {
        final EmbeddedChannel first = channel(256);
        final EmbeddedChannel second = channel(-1);
        final BroadcastWriter.Route toFirst = route(first, 256);
        final BroadcastWriter.Route toSecond = route(second, -1);
        final boolean started = this.batch.start();
        for (int turn = 0; turn < 3; ++turn) {
            assertTrue(this.batch.add(toFirst, new ClientboundKeepAlivePacket(turn), null));
            assertTrue(this.batch.add(toSecond, new ClientboundKeepAlivePacket(turn), null));
        }
        this.batch.end(started);

        final EmbeddedChannel ordinary = channel(256);
        final EmbeddedChannel plain = channel(-1);
        for (int turn = 0; turn < 3; ++turn) {
            ordinary.write(new ClientboundKeepAlivePacket(turn));
            plain.write(new ClientboundKeepAlivePacket(turn));
        }
        assertEquals(String.join("", sent(ordinary)), String.join("", sent(first)));
        assertEquals(String.join("", sent(plain)), String.join("", sent(second)));
    }

    @Test
    public void tellsEveryListenerOnce() {
        final EmbeddedChannel channel = channel(256);
        final BroadcastWriter.Route route = route(channel, 256);
        final List<String> told = new ArrayList<>();
        final boolean started = this.batch.start();
        this.batch.add(route, new ClientboundKeepAlivePacket(1L), future -> told.add("first " + future.isSuccess()));
        this.batch.add(route, new ClientboundKeepAlivePacket(2L), null);
        this.batch.add(route, new ClientboundKeepAlivePacket(3L), future -> told.add("last " + future.isSuccess()));
        this.batch.end(started);
        assertEquals(List.of(), told);
        channel.flushOutbound();
        assertEquals(List.of("first true", "last true"), told);
        this.batch.add(route, new ClientboundKeepAlivePacket(4L), null);
        sent(channel);
        assertEquals(2, told.size());
    }

    @Test
    public void leavesAPacketThatCannotBeWrittenAndKeepsTheOthers() {
        final EmbeddedChannel channel = channel(256);
        final EmbeddedChannel ordinary = channel(256);
        final BroadcastWriter.Route route = route(channel, 256);
        final boolean started = this.batch.start();
        assertTrue(this.batch.add(route, new ClientboundKeepAlivePacket(1L), null));
        assertFalse(this.batch.add(route, payload(9_000_000), null));
        assertTrue(this.batch.add(route, new ClientboundKeepAlivePacket(2L), null));
        this.batch.end(started);
        ordinary.write(new ClientboundKeepAlivePacket(1L));
        ordinary.write(new ClientboundKeepAlivePacket(2L));
        assertEquals(String.join("", sent(ordinary)), String.join("", sent(channel)));
    }

    @Test
    public void leavesPacketsToAnyoneWhoWantsToSeeThem() {
        final EmbeddedChannel channel = channel(256, new ChannelDuplexHandler());
        assertFalse(this.batch.add(route(channel, 256), new ClientboundKeepAlivePacket(1L), null));
        assertEquals(List.of(), sent(channel));
    }

    @Test
    public void writesTheSameMessageAsOftenAsItIsSent() {
        final Component same = Component.text("hello ").append(Component.translatable("item.minecraft.stick"));
        for (final Locale locale : new Locale[] {null, Locale.US, Locale.GERMANY}) {
            for (int receiver = 0; receiver < 4; ++receiver) {
                final EmbeddedChannel ordinary = channel(64);
                final EmbeddedChannel channel = channel(64);
                ordinary.attr(PaperAdventure.LOCALE_ATTRIBUTE).set(locale);
                channel.attr(PaperAdventure.LOCALE_ATTRIBUTE).set(locale);
                final boolean started = this.batch.start();
                for (final Component content : List.of(same, Component.text("other " + receiver), same)) {
                    ordinary.write(chat(content));
                    assertTrue(this.batch.add(route(channel, 64), chat(content), null));
                }
                this.batch.end(started);
                assertEquals(String.join("", sent(ordinary)), String.join("", sent(channel)));
            }
        }
    }
}
