package io.canvasmc.canvas.network;

import ca.spottedleaf.concurrentutil.util.ConcurrentUtil;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.EventLoop;
import io.papermc.paper.threadedregions.RegionizedWorldData;
import io.papermc.paper.threadedregions.TickRegionScheduler;
import java.lang.invoke.VarHandle;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.BundlePacket;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundSetDefaultSpawnPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;

/**
 * What everyone online is sent, each packet written down one time. A connection remembers the last line it was written, and its
 * event loop writes it the ones behind that.
 *
 * @implNote Whatever is queued for a connection puts the lines so far in front of it, so a player still gets everything in the
 *     order it was sent. New lines leave with what the player's region flushes at the end of its tick, and a connection that
 *     wasn't flushed for a whole global tick is written them then. The lines every connection is past are held by nobody.
 */
public final class Announcements {
    private final Map<EventLoop, Set<Connection>> listening = new ConcurrentHashMap<>();
    private final Set<ServerPlayer> others = ConcurrentHashMap.newKeySet(); // who has to be sent each packet
    private volatile Line last = new Line(null, Audience.EVERYONE);
    private Line due = this.last; // the last line at the global tick before, only touched by global ticks
    private Line written = this.last;

    /**
     * Who of the players online a line is for, which is asked once it is written to each.
     */
    public enum Audience {
        EVERYONE,
        SYSTEM_MESSAGES,
        CHAT,
        PLAYER_LIST // who was sent the list before the line was
    }

    /**
     * Starts writing the player what is announced from now on
     *
     * @param player
     *     the player
     */
    public void join(final ServerPlayer player) {
        final Connection connection = player.connection.connection;
        final EventLoop eventLoop = player.connection.canvas$takesBroadcasts ? connection.canvas$eventLoop() : null;
        if (eventLoop == null) {
            this.others.add(player);
            return;
        }

        connection.canvas$hear(this);
        this.listening.computeIfAbsent(eventLoop, _ -> ConcurrentHashMap.newKeySet()).add(connection);
    }

    /**
     * Stops writing the player what is announced
     *
     * @param player
     *     the player
     */
    public void leave(final ServerPlayer player) {
        this.others.remove(player);
        final Connection connection = player.connection.connection;
        final EventLoop eventLoop = connection.canvas$eventLoop();
        final Set<Connection> connections = eventLoop == null ? null : this.listening.get(eventLoop);
        if (connections != null && connections.remove(connection)) {
            connection.canvas$stopHearing();
        }
    }

    /**
     * Gets the last line there is
     *
     * @return the line
     */
    public Line last() {
        return this.last;
    }

    /**
     * Gets if a packet may be announced, for which it has to be the same for everyone
     *
     * @param packet
     *     the packet
     *
     * @return {@code true} if it may, {@code false} if each player has to be sent it
     */
    public static boolean takes(final Packet<?> packet) {
        return !packet.isTerminal() && !packet.hasFinishListener() && packet.isReady() && packet.getExtraPackets() == null
            && !(packet instanceof BundlePacket<?>) && !(packet instanceof ClientboundSetDefaultSpawnPositionPacket);
    }

    /**
     * Sends the packet to everyone online
     *
     * @param packet
     *     the packet, one this {@link #takes}
     * @param audience
     *     who it is for
     */
    public void send(final Packet<?> packet, final Audience audience) {
        final RegionizedWorldData worldData = TickRegionScheduler.getCurrentRegionizedWorldData();
        if (worldData != null) {
            worldData.getNearbyPlayers().canvas$broadcasts().release(); // what the region sends next comes after this
        }

        final Line line = new Line(packet, audience);
        while (true) {
            final Line last = this.last;
            line.index = last.index + 1L;
            if (Line.NEXT.compareAndSet(last, null, line)) {
                this.last = line;
                break;
            }
            Thread.onSpinWait(); // the one that was first is about to set the last line
        }

        for (final ServerPlayer player : this.others) {
            if (line.isFor(player)) {
                player.connection.send(packet, line.listener(player));
            }
        }
    }

    /**
     * Has the connections that weren't flushed since the last global tick written what was announced before it
     */
    public void tick() {
        final Line due = this.due;
        this.due = this.last;
        if (due == this.written) {
            return;
        }

        this.written = due;
        this.listening.forEach((eventLoop, connections) -> {
            try {
                eventLoop.execute(() -> {
                    for (final Connection connection : connections) {
                        connection.canvas$catchUp(due);
                    }
                });
            } catch (final RejectedExecutionException ignored) {
                // the server stops
            }
        });
    }

    /**
     * A packet that was announced.
     */
    public static final class Line {
        private static final VarHandle NEXT = ConcurrentUtil.getVarHandle(Line.class, "next", Line.class);

        private final @Nullable Packet<?> packet; // null for the first
        private final Audience audience;
        private long index; // final once another line leads here
        private volatile @Nullable Line next;
        private volatile @Nullable Frame frames;

        private Line(final @Nullable Packet<?> packet, final Audience audience) {
            this.packet = packet;
            this.audience = audience;
        }

        /**
         * Gets where the line is, counted from the first
         *
         * @return the index
         */
        public long index() {
            return this.index;
        }

        /**
         * Gets the line behind this one
         *
         * @return the line, or {@code null} if there is none yet
         */
        public @Nullable Line next() {
            return this.next;
        }

        /**
         * Gets what was announced
         *
         * @return the packet
         */
        public Packet<?> packet() {
            return Objects.requireNonNull(this.packet);
        }

        /**
         * Gets if the line is for the player
         *
         * @param player
         *     the player
         *
         * @return {@code true} if it is, {@code false} if the player doesn't want to get it or already knows of it
         */
        public boolean isFor(final ServerPlayer player) {
            return switch (this.audience) {
                case EVERYONE -> true;
                case SYSTEM_MESSAGES -> player.acceptsSystemMessages(this.packet instanceof final ClientboundSystemChatPacket message && message.overlay());
                case CHAT -> player.acceptsChatMessages();
                case PLAYER_LIST -> this.index > player.canvas$listedAt;
            };
        }

        /**
         * Gets who is told when the line can't be written to the player
         *
         * @param player
         *     the player
         *
         * @return the listener, or {@code null} if nobody is
         */
        public @Nullable ChannelFutureListener listener(final ServerPlayer player) {
            return this.packet instanceof final ClientboundSystemChatPacket message && this.audience == Audience.SYSTEM_MESSAGES ? player.canvas$undelivered(message.content()) : null;
        }

        byte @Nullable [] frame(final int threshold, final @Nullable Locale locale) {
            for (Frame frame = this.frames; frame != null; frame = frame.next) {
                if (frame.threshold == threshold && Objects.equals(frame.locale, locale)) {
                    return frame.bytes;
                }
            }
            return null;
        }

        // several event loops may keep the same one, or lose another's, for it to be written anew
        void keep(final int threshold, final @Nullable Locale locale, final byte[] bytes) {
            this.frames = new Frame(threshold, locale, bytes, this.frames);
        }
    }

    private record Frame(int threshold, @Nullable Locale locale, byte[] bytes, @Nullable Frame next) {
    }
}
