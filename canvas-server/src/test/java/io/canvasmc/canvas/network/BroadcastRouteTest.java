package io.canvasmc.canvas.network;

import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelPipeline;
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
        return BroadcastWriter.Route.of(new EmbeddedChannel(handlers).pipeline(), threshold);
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

    @Test
    public void isTheSameWhileTheHandlersAre() {
        final CompressionEncoder compressor = new CompressionEncoder(THRESHOLD);
        final ChannelPipeline pipeline = new EmbeddedChannel(this.prepender, compressor, encoder()).pipeline();
        final BroadcastWriter.Route route = BroadcastWriter.Route.of(pipeline, THRESHOLD);
        assertTrue(route.leadsThrough(pipeline));

        pipeline.addLast("listener", new ChannelInboundHandlerAdapter());
        assertFalse(route.leadsThrough(pipeline));
        pipeline.remove("listener");
        assertTrue(route.leadsThrough(pipeline));
        pipeline.addFirst("listener", new ChannelInboundHandlerAdapter());
        assertFalse(route.leadsThrough(pipeline));
        pipeline.remove("listener");

        compressor.setThreshold(THRESHOLD + 1);
        assertFalse(route.leadsThrough(pipeline));
        compressor.setThreshold(THRESHOLD);
        assertTrue(route.leadsThrough(pipeline));

        pipeline.replace(PacketEncoder.class, "encoder", encoder());
        assertFalse(route.leadsThrough(pipeline));
        pipeline.removeLast();
        assertFalse(route.leadsThrough(pipeline));
    }

    @Test
    public void isTheSameWhileThereAreNoHandlers() {
        final ChannelPipeline pipeline = new EmbeddedChannel().pipeline();
        final BroadcastWriter.Route route = BroadcastWriter.Route.of(pipeline, THRESHOLD);
        assertTrue(route.leadsThrough(pipeline));
        pipeline.addLast(new ChannelInboundHandlerAdapter());
        assertFalse(route.leadsThrough(pipeline));
    }
}
