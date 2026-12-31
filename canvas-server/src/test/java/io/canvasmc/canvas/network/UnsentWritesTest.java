package io.canvasmc.canvas.network;

import io.canvasmc.canvas.world.entities.ViewerSlots;
import io.netty.buffer.AbstractByteBufAllocator;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelOutboundBuffer;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketEncoder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.VarInt;
import net.minecraft.network.Varint21LengthFieldPrepender;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that a client which takes its packets slowly gets the same bytes as any other, and that little is held for it meanwhile.
 */
@Normal
public class UnsentWritesTest {
    private static final int WORDS = 2;
    private static final int ENTRIES = 700;
    private static final int LARGEST_WRITE = 64 * 1024;
    private static final int MOST_UNSENT = 128 * 1024 + ENTRIES * 128 + LARGEST_WRITE;

    // takes as many buffers with each flush as it is told
    private static final class SlowChannel extends EmbeddedChannel {
        private final ByteBuf wire = Unpooled.buffer();
        private int takes;

        private SlowChannel(final ChannelHandler... handlers) {
            super(handlers);
        }

        @Override
        protected void doWrite(final ChannelOutboundBuffer unsent) {
            for (Object next = unsent.current(); this.takes > 0 && next != null; next = unsent.current()) {
                --this.takes;
                this.wire.writeBytes(((ByteBuf) next).duplicate());
                unsent.remove();
            }
        }

        private void take(final int buffers) {
            this.takes = buffers;
            this.flush();
            this.takes = 0;
        }
    }

    private final Connection connection = new Connection(PacketFlow.SERVERBOUND);
    private final SlowChannel channel = new SlowChannel(handlers());
    private final ByteBuf expected = Unpooled.buffer();
    private final List<ByteBuf> bodies = new ArrayList<>();

    private static ChannelHandler[] handlers() {
        return new ChannelHandler[] {
            new Varint21LengthFieldPrepender(),
            new PacketEncoder<ClientGamePacketListener>(GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(RegistryAccess.EMPTY)))
        };
    }

    private static BroadcastLog.Pages pages(final Random random, final int entries) {
        final BroadcastLog.Pages pages = new BroadcastLog.Pages(new BroadcastLog(new ViewerSlots()), Thread.currentThread(), WORDS, -1);
        final int[] ends = new int[entries];
        final ByteBuf bytes = Unpooled.buffer();
        for (int entry = 0; entry < entries; ++entry) {
            pages.add(new ClientboundSetHeldSlotPacket(0), random.longs(WORDS).toArray(), Unpooled.buffer());
            if (random.nextInt(40) != 0) { // the others are left to each connection
                final byte[] body = new byte[random.nextInt(1, 125)];
                random.nextBytes(body);
                VarInt.write(bytes, body.length);
                bytes.writeBytes(body);
            }
            ends[entry] = bytes.writerIndex();
        }
        pages.ends = ends;
        pages.bytes = Arrays.copyOf(bytes.array(), bytes.writerIndex());
        return pages;
    }

    private ChannelFuture writeAlone(final byte[] body) {
        VarInt.write(this.expected, body.length);
        this.expected.writeBytes(body);
        final ByteBuf buffer = Unpooled.copiedBuffer(body);
        this.bodies.add(buffer);
        return this.channel.write(buffer);
    }

    private void broadcast(final BroadcastLog.Pages pages, final int slot, final int from) {
        final BroadcastLog.Range range = new BroadcastLog.Range(pages, this.connection, slot, from);
        final int[] next = {from};
        final BroadcastWriter.Route route = BroadcastWriter.Route.of(this.channel.pipeline(), range.threshold());
        assertTrue(route.framed());
        BroadcastWriter.write(range, route, _ -> {
            this.expect(pages, slot, next, true);
            this.writeAlone(new byte[] {1, 2, 3});
        });
        this.expect(pages, slot, next, false);
    }

    // adds what is shared up to the next packet that isn't
    private void expect(final BroadcastLog.Pages pages, final int slot, final int[] next, final boolean stops) {
        for (; next[0] < pages.size; ++next[0]) {
            final int entry = next[0];
            if ((pages.received(slot, entry, entry + 1) >>> entry & 1L) == 0L) {
                continue;
            }

            final int start = entry == 0 ? 0 : pages.ends[entry - 1];
            if (start == pages.ends[entry]) {
                assertTrue(stops);
                ++next[0];
                return;
            }
            this.expected.writeBytes(pages.bytes, start, pages.ends[entry] - start);
        }
        assertFalse(stops);
    }

    private void assertSame() {
        final byte[] expected = new byte[this.expected.readableBytes()];
        this.expected.getBytes(0, expected);
        final byte[] sent = new byte[this.channel.wire.readableBytes()];
        this.channel.wire.getBytes(0, sent);
        assertArrayEquals(expected, sent);
    }

    @RepeatedTest(40)
    public void sendsEverythingInOrder(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        for (int step = 0; step < 400; ++step) {
            switch (random.nextInt(6)) {
                case 0 -> {
                    final byte[] body = new byte[random.nextInt(4) == 0 ? random.nextInt(1, LARGEST_WRITE) : random.nextInt(1, 200)];
                    random.nextBytes(body);
                    this.writeAlone(body);
                }
                case 1 -> this.channel.take(random.nextInt(8));
                default -> {
                    final BroadcastLog.Pages pages = pages(random, random.nextInt(1, ENTRIES));
                    this.broadcast(pages, random.nextInt(WORDS << 6), random.nextInt(pages.size));
                }
            }
        }
        assertNotNull(this.connection.canvas$unsentWrites);

        while (this.channel.wire.readableBytes() < this.expected.readableBytes()) {
            final int before = this.channel.wire.readableBytes();
            this.channel.take(1 + random.nextInt(30));
            assertTrue(this.channel.wire.readableBytes() > before);
        }
        assertSame();
        assertTrue(this.connection.canvas$unsentWrites.isEmpty());
        assertEquals(0L, UnsentWrites.unsentBytes(this.channel));
    }

    @Test
    public void holdsLittleForAClientThatTakesNothing() {
        final Random random = new Random(1L);
        long shared = 0L;
        for (int tick = 0; tick < 600; ++tick) {
            final BroadcastLog.Pages pages = pages(random, ENTRIES);
            this.broadcast(pages, 5, 0);
            this.channel.flush();
            shared += pages.bytes.length;
        }

        assertTrue(shared > 20L * 1024L * 1024L);
        assertTrue(UnsentWrites.unsentBytes(this.channel) <= MOST_UNSENT);
        this.channel.take(Integer.MAX_VALUE);
        assertSame();
    }

    @Test
    public void writesAtOnceForAClientThatKeepsUp() {
        final Random random = new Random(2L);
        for (int tick = 0; tick < 100; ++tick) {
            this.broadcast(pages(random, ENTRIES), 5, 0);
            this.channel.take(Integer.MAX_VALUE);
        }
        assertSame();
        assertNull(this.connection.canvas$unsentWrites);
    }

    @Test
    public void releasesWhatWaitsForAClientThatLeaves() {
        final Random random = new Random(3L);
        final List<ChannelFuture> writes = new ArrayList<>();
        for (int tick = 0; tick < 50; ++tick) {
            this.broadcast(pages(random, ENTRIES), 5, 0);
            writes.add(this.writeAlone(new byte[100]));
            this.channel.flush();
        }
        assertFalse(this.connection.canvas$unsentWrites.isEmpty());

        this.channel.close();
        this.channel.runPendingTasks();
        for (final ChannelFuture write : writes) {
            assertTrue(write.isDone() && !write.isSuccess());
        }
        for (final ByteBuf body : this.bodies) {
            assertEquals(0, body.refCnt());
        }
        assertNull(this.connection.canvas$unsentWrites);
    }

    @Test
    public void writesTheNextRangeWholeAfterOneFailed() {
        final EmbeddedChannel full = new EmbeddedChannel(handlers());
        full.config().setAllocator(new FullAllocator());
        final BroadcastLog.Range failing = new BroadcastLog.Range(pages(new Random(4L), ENTRIES), this.connection, 5, 0);
        final BroadcastWriter.Route route = BroadcastWriter.Route.of(full.pipeline(), failing.threshold());
        assertThrows(OutOfMemoryError.class, () -> BroadcastWriter.write(failing, route, _ -> {
        }));

        this.broadcast(pages(new Random(5L), 20), 5, 0);
        this.channel.take(Integer.MAX_VALUE);
        assertSame();
    }

    private static final class FullAllocator extends AbstractByteBufAllocator {
        private FullAllocator() {
            super(true);
        }

        @Override
        protected ByteBuf newHeapBuffer(final int initialCapacity, final int maxCapacity) {
            throw new OutOfMemoryError();
        }

        @Override
        protected ByteBuf newDirectBuffer(final int initialCapacity, final int maxCapacity) {
            throw new OutOfMemoryError();
        }

        @Override
        public boolean isDirectBufferPooled() {
            return false;
        }
    }
}
