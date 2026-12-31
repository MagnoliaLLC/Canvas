package io.canvasmc.canvas.util;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Checks when flushes reach the socket, and that none is lost.
 */
@Normal
public class FlushMergerTest {

    private static final class Flushes extends ChannelOutboundHandlerAdapter {
        private int count;

        @Override
        public void flush(final ChannelHandlerContext ctx) {
            ++this.count;
            ctx.flush();
        }
    }

    private final Flushes flushes = new Flushes();
    private final EmbeddedChannel channel = new EmbeddedChannel(this.flushes, new FlushMerger());

    // the embedded channel's own flush runs its tasks right away
    private void flush() {
        this.channel.pipeline().flush();
    }

    @Test
    public void mergesUntilTheLoopIsDone() {
        this.flush();
        this.flush();
        this.flush();
        assertEquals(0, this.flushes.count);
        this.channel.runPendingTasks();
        assertEquals(1, this.flushes.count);

        this.channel.runPendingTasks();
        assertEquals(1, this.flushes.count);
        this.flush();
        this.channel.runPendingTasks();
        assertEquals(2, this.flushes.count);
    }

    @Test
    public void waitsForTheEndOfARead() {
        this.channel.pipeline().fireChannelRead(1);
        this.flush();
        this.flush();
        this.channel.runPendingTasks();
        assertEquals(0, this.flushes.count);
        this.channel.pipeline().fireChannelReadComplete();
        assertEquals(1, this.flushes.count);
    }

    @Test
    public void flushesWhatWaitedWhenAReadStarts() {
        this.flush();
        this.channel.pipeline().fireChannelRead(1);
        this.channel.runPendingTasks();
        assertEquals(0, this.flushes.count);
        this.channel.pipeline().fireChannelReadComplete();
        assertEquals(1, this.flushes.count);

        this.flush();
        this.channel.runPendingTasks();
        assertEquals(2, this.flushes.count);
    }

    @Test
    public void flushesBeforeItCloses() {
        this.flush();
        this.channel.pipeline().close();
        assertEquals(1, this.flushes.count);
    }

    @Test
    public void flushesWhenItIsTakenOut() {
        this.flush();
        this.channel.pipeline().remove(FlushMerger.class);
        assertEquals(1, this.flushes.count);
        this.channel.runPendingTasks();
        assertEquals(1, this.flushes.count);
    }

    @Test
    public void holdsOnlySoMany() {
        for (int i = 0; i < 256; ++i) {
            this.flush();
        }
        assertEquals(1, this.flushes.count);
    }

    @Test
    public void channelsDoNotWaitForEachOther() {
        final Flushes otherFlushes = new Flushes();
        final EmbeddedChannel other = new EmbeddedChannel(otherFlushes, new FlushMerger());
        this.flush();
        other.pipeline().flush();
        other.runPendingTasks();
        assertEquals(1, otherFlushes.count);
        this.channel.runPendingTasks();
        assertEquals(1, this.flushes.count);
    }
}
