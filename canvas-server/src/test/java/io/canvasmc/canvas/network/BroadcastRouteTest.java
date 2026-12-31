package io.canvasmc.canvas.network;

import io.canvasmc.canvas.world.entities.ViewerSlots;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.CompressionEncoder;
import net.minecraft.network.PacketEncoder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.Varint21LengthFieldPrepender;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.GameProtocols;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that what is written for everyone enters each pipeline where nobody else's handler misses it.
 */
@Normal
public class BroadcastRouteTest {
    private static final int THRESHOLD = 256;

    private final ChannelHandler prepender = new Varint21LengthFieldPrepender();

    // one for each pipeline, as netty lets nobody share it
    private static ChannelHandler encoder() {
        return new PacketEncoder<ClientGamePacketListener>(GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(RegistryAccess.EMPTY)));
    }

    private static BroadcastWriter.Route route(final int threshold, final ChannelHandler... handlers) {
        final BroadcastLog.Pages pages = new BroadcastLog.Pages(new BroadcastLog(new ViewerSlots()), Thread.currentThread(), 1, threshold);
        return BroadcastWriter.Route.of(new EmbeddedChannel(handlers).pipeline(), new BroadcastLog.Range(pages, null, 0, 0));
    }

    @Test
    public void entersWithItsLengthWhereNobodyListens() {
        final BroadcastWriter.Route plain = route(-1, this.prepender, new ChannelInboundHandlerAdapter(), encoder());
        assertSame(this.prepender, plain.context().handler());
        assertTrue(plain.framed());

        final BroadcastWriter.Route compressed = route(THRESHOLD, this.prepender, new CompressionEncoder(THRESHOLD), encoder());
        assertSame(this.prepender, compressed.context().handler());
        assertTrue(compressed.framed());
    }

    @Test
    public void entersBehindTheEncoderWhereSomebodyListensToWhatItWrote() {
        final BroadcastWriter.Route route = route(-1, this.prepender, new ChannelDuplexHandler(), encoder());
        assertSame(PacketEncoder.class, route.context().handler().getClass());
        assertFalse(route.framed());
    }

    @Test
    public void entersBehindTheEncoderWhereItIsCompressedDifferently() {
        assertSame(PacketEncoder.class, route(THRESHOLD, this.prepender, new CompressionEncoder(THRESHOLD + 1), encoder()).context().handler().getClass());
        assertSame(PacketEncoder.class, route(THRESHOLD, this.prepender, encoder()).context().handler().getClass());
        assertSame(PacketEncoder.class, route(-1, this.prepender, new CompressionEncoder(THRESHOLD), encoder()).context().handler().getClass());
    }

    @Test
    public void doesNotEnterWhereSomebodyListensToPackets() {
        assertNull(route(-1, this.prepender, encoder(), new ChannelDuplexHandler()).context());
        assertNull(route(-1, encoder()).context());
        assertNull(route(-1).context());
    }
}
