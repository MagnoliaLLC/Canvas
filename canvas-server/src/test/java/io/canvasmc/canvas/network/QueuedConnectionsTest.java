package io.canvasmc.canvas.network;

import io.canvasmc.canvas.world.entities.ViewerSlots;
import io.netty.bootstrap.Bootstrap;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.EventLoop;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.local.LocalAddress;
import io.netty.channel.local.LocalChannel;
import io.netty.channel.local.LocalIoHandler;
import io.netty.channel.local.LocalServerChannel;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that every connection writes and flushes everything it was sent, in order, while a region broadcasts, sends to single
 * players and hands their connections over, and other threads send to the same ones.
 */
@Normal
public class QueuedConnectionsTest {
    private static final int CONNECTIONS = 6;
    private static final int OTHERS = 3;
    private static final int ROUNDS = 300;
    private static final int REGION = OTHERS; // as a sender

    private record Numbered(int sender, int number, boolean[] ready) implements Packet<ClientGamePacketListener> {
        @Override
        public PacketType<Numbered> type() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void handle(final ClientGamePacketListener listener) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean isReady() {
            synchronized (this.ready) {
                return this.ready[0];
            }
        }

        private void makeReady() {
            synchronized (this.ready) {
                this.ready[0] = true;
            }
        }
    }

    // only used on its event loop
    private static final class Wire extends ChannelOutboundHandlerAdapter {
        private final List<Numbered> written = new ArrayList<>();
        private int flushed;

        @Override
        public void write(final ChannelHandlerContext context, final Object message, final ChannelPromise promise) {
            this.written.add((Numbered) message);
            promise.trySuccess();
        }

        @Override
        public void flush(final ChannelHandlerContext context) {
            this.flushed = this.written.size();
        }
    }

    private final EventLoopGroup group = new MultiThreadIoEventLoopGroup(2, LocalIoHandler.newFactory());
    private final ExecutorService threads = Executors.newFixedThreadPool(OTHERS + 1);
    private final Connection[] connections = new Connection[CONNECTIONS];
    private final Wire[] wires = new Wire[CONNECTIONS];
    private final List<Future<int[][]>> senders = new ArrayList<>();
    private QueuedConnections unflushed; // the region's, as the next one is only its own
    private final BitSet added = new BitSet();

    @BeforeEach
    public void connect() throws Exception {
        for (int index = 0; index < CONNECTIONS; ++index) {
            final Connection connection = this.connections[index] = new Connection(PacketFlow.SERVERBOUND);
            final Wire wire = this.wires[index] = new Wire();
            final Channel server = new ServerBootstrap().group(this.group).channel(LocalServerChannel.class).childHandler(new ChannelInitializer<>() {
                @Override
                protected void initChannel(final Channel channel) {
                    channel.pipeline().addLast(wire, connection);
                }
            }).bind(LocalAddress.ANY).sync().channel();
            new Bootstrap().group(this.group).channel(LocalChannel.class).handler(new ChannelInboundHandlerAdapter()).connect(server.localAddress()).sync();
            while (connection.canvas$eventLoop() == null) {
                Thread.onSpinWait();
            }
        }
    }

    @AfterEach
    public void stop() {
        this.threads.shutdownNow();
        this.group.shutdownGracefully(0L, 1L, TimeUnit.SECONDS);
    }

    private static void set(final Class<?> owner, final Object object, final String name, final Object value) throws ReflectiveOperationException {
        final Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(object, value);
    }

    private ServerPlayer player(final int index) throws ReflectiveOperationException {
        final ServerPlayer player = Mockito.mock(ServerPlayer.class);
        final ServerGamePacketListenerImpl listener = Mockito.mock(ServerGamePacketListenerImpl.class, Mockito.withSettings().stubOnly());
        set(ServerCommonPacketListenerImpl.class, listener, "connection", this.connections[index]);
        set(ServerGamePacketListenerImpl.class, listener, "canvas$takesBroadcasts", true);
        Mockito.when(listener.canvas$flushesLater()).thenAnswer(_ -> {
            this.flushLater(index);
            return true;
        });
        player.connection = listener;
        return player;
    }

    private void flushLater(final int index) {
        if (!this.added.get(index)) {
            this.added.set(index);
            this.unflushed.add(this.connections[index]);
        }
    }

    // returns what the sender sent each connection last
    private int[][] sendFromElsewhere(final int sender, final long seed) {
        final Random random = new Random(seed);
        final int[][] sent = new int[1][CONNECTIONS];
        for (int packet = 0; packet < ROUNDS * 10; ++packet) {
            final int index = random.nextInt(CONNECTIONS);
            final boolean ready = random.nextInt(8) != 0;
            final Numbered numbered = new Numbered(sender, ++sent[0][index], new boolean[] {ready});
            this.connections[index].send(numbered);
            if (!ready) {
                Thread.yield();
                numbered.makeReady();
                this.connections[index].flushChannel();
            }
            for (int spin = random.nextInt(200); spin > 0; --spin) {
                Thread.onSpinWait();
            }
        }
        return sent;
    }

    private int[][] sendFromRegion(final long seed) throws ReflectiveOperationException {
        final Random random = new Random(seed);
        final int[][] sent = new int[1][CONNECTIONS];
        final ViewerSlots slots = new ViewerSlots();
        for (int index = 0; index < CONNECTIONS; ++index) {
            assertEquals(index, slots.add(this.player(index)));
        }

        final BroadcastLog log = new BroadcastLog(slots);
        final int[] everyone = new int[1]; // broadcasts share a number, so each counts for those it skips too
        for (int round = 0; round < ROUNDS; ++round) {
            log.open(-1);
            this.unflushed = new QueuedConnections(true);
            this.added.clear();
            for (int step = random.nextInt(25); step > 0; --step) {
                final Numbered numbered = new Numbered(REGION, ++everyone[0], new boolean[] {true});
                switch (random.nextInt(8)) {
                    case 0 -> {
                        final int index = random.nextInt(CONNECTIONS);
                        this.flushLater(index);
                        this.connections[index].send(numbered, null, false, true);
                        ++sent[0][index];
                    }
                    case 1 -> {
                        final QueuedConnections held = new QueuedConnections(false);
                        for (final Connection connection : this.connections) {
                            held.add(connection);
                        }
                        log.release();
                        held.handOver();
                    }
                    default -> {
                        final long[] audience = log.audience(numbered);
                        audience[0] = random.nextLong(1L << CONNECTIONS);
                        for (int index = 0; index < CONNECTIONS; ++index) {
                            sent[0][index] += (int) (audience[0] >>> index & 1L);
                        }
                        log.send(numbered);
                    }
                }
            }
            log.close();
            this.unflushed.handOver();
        }
        return sent;
    }

    // puts a channel in front that notes the packets its event loop is handed, as some plugins do to change them
    private static List<Numbered> wrap(final Connection connection) {
        final List<Numbered> handed = Collections.synchronizedList(new ArrayList<>());
        final Channel channel = connection.channel;
        final EventLoop eventLoop = (EventLoop) Proxy.newProxyInstance(EventLoop.class.getClassLoader(), new Class<?>[] {EventLoop.class}, (_, method, arguments) -> {
            if (method.getName().equals("execute")) {
                for (final Field field : arguments[0].getClass().getDeclaredFields()) {
                    if (field.getType() == Packet.class) {
                        field.setAccessible(true);
                        handed.add((Numbered) field.get(arguments[0]));
                    }
                }
            }
            return method.invoke(channel.eventLoop(), arguments);
        });
        connection.channel = (Channel) Proxy.newProxyInstance(Channel.class.getClassLoader(), new Class<?>[] {Channel.class}, (_, method, arguments) ->
            method.getName().equals("eventLoop") ? eventLoop : method.invoke(channel, arguments));
        return handed;
    }

    @Test
    @Timeout(60)
    public void handsEachPacketToTheChannelOfAPlugin() throws Exception {
        final Connection connection = this.connections[0];
        final List<Numbered> handed = wrap(connection);
        final ServerGamePacketListenerImpl listener = this.player(0).connection;
        assertFalse(BroadcastLog.takesBroadcasts(listener));

        final List<Numbered> sent = new ArrayList<>();
        for (int round = 0; round < ROUNDS; ++round) {
            final QueuedConnections queued = new QueuedConnections(round % 2 == 0);
            queued.add(connection);
            for (int packet = 0; packet < 5; ++packet) {
                final Numbered numbered = new Numbered(REGION, sent.size(), new boolean[] {true});
                sent.add(numbered);
                connection.send(numbered, null, packet == 4, packet != 2);
            }
            queued.handOver();
        }
        connection.flushChannel();
        for (int wait = 0; wait < 10; ++wait) {
            connection.canvas$eventLoop().submit(() -> {
            }).sync();
        }

        assertEquals(sent, handed);
        assertEquals(sent, this.wires[0].written);
        assertEquals(sent.size(), this.wires[0].flushed, "flushed");
    }

    private void start(final Callable<int[][]> sender) {
        this.senders.add(this.threads.submit(sender));
    }

    @RepeatedTest(10)
    @Timeout(60)
    public void writesAndFlushesEverythingInOrder(final RepetitionInfo repetition) throws Exception {
        final long seed = repetition.getCurrentRepetition() * 31L;
        for (int sender = 0; sender < OTHERS; ++sender) {
            final int number = sender;
            this.start(() -> this.sendFromElsewhere(number, seed + number));
        }
        this.start(() -> this.sendFromRegion(seed + REGION));

        final int[][] sent = new int[OTHERS + 1][];
        for (int sender = 0; sender <= OTHERS; ++sender) {
            sent[sender] = this.senders.get(sender).get()[0];
        }

        for (int index = 0; index < CONNECTIONS; ++index) {
            final EventLoop eventLoop = this.connections[index].canvas$eventLoop();
            for (int wait = 0; wait < 10; ++wait) { // tasks may have posted others
                eventLoop.submit(() -> {
                }).sync();
            }

            final Wire wire = this.wires[index];
            final int[] count = new int[OTHERS + 1];
            final int[] last = new int[OTHERS + 1];
            for (final Numbered numbered : wire.written) {
                final int sender = numbered.sender();
                assertTrue(numbered.number() > last[sender], "sender " + sender + " sent " + numbered.number() + " after " + last[sender]);
                last[sender] = numbered.number();
                ++count[sender];
            }
            for (int sender = 0; sender <= OTHERS; ++sender) {
                assertEquals(sent[sender][index], count[sender], "written of sender " + sender);
            }
            assertEquals(wire.written.size(), wire.flushed, "flushed");
        }
    }
}
