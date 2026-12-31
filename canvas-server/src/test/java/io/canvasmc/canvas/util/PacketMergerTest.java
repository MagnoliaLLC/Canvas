package io.canvasmc.canvas.util;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFuture;
import io.netty.channel.embedded.EmbeddedChannel;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;

/**
 * Checks that packets are joined in order, and that one which can't be is let go of.
 */
@Normal
public class PacketMergerTest {

    private static ByteBuf packet(final int value) {
        return Unpooled.buffer(64).writeInt(value);
    }

    @Test
    public void joinsWhatIsWrittenBetweenFlushes() {
        final EmbeddedChannel channel = new EmbeddedChannel(new PacketMerger());
        final ChannelFuture first = channel.write(packet(1));
        final ChannelFuture second = channel.write(packet(2));
        channel.flush();
        final ByteBuf sent = channel.readOutbound();
        assertEquals(1, sent.readInt());
        assertEquals(2, sent.readInt());
        assertFalse(sent.isReadable());
        assertTrue(first.isSuccess() && second.isSuccess());
        sent.release();
        assertFalse(channel.finish());
    }

    @Test
    public void letsGoOfAPacketThatDoesNotFit() {
        final EmbeddedChannel channel = new EmbeddedChannel(new PacketMerger());
        final ByteBuf held = Mockito.spy(packet(1));
        Mockito.doThrow(new OutOfMemoryError("none left")).when(held).writeBytes(any(ByteBuf.class));
        final ByteBuf lost = packet(2);
        channel.write(held);
        final ChannelFuture failed = channel.write(lost);
        channel.runPendingTasks();
        assertEquals(0, lost.refCnt());
        assertTrue(failed.cause() instanceof OutOfMemoryError);
        channel.close();
        channel.releaseOutbound();
    }
}
