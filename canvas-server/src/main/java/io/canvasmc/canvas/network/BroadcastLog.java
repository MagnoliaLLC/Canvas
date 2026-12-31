package io.canvasmc.canvas.network;

import io.canvasmc.canvas.world.entities.ViewerSlots;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.network.Connection;
import net.minecraft.network.RateKickingConnection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundAnimatePacket;
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket;
import net.minecraft.network.protocol.game.ClientboundBlockEventPacket;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundLevelEventPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundMoveMinecartPacket;
import net.minecraft.network.protocol.game.ClientboundProjectilePowerPacket;
import net.minecraft.network.protocol.game.ClientboundRotateHeadPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityLinkPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundTakeItemEntityPacket;
import net.minecraft.network.protocol.game.ClientboundTrackedWaypointPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateAttributesPacket;
import net.minecraft.network.syncher.EntityDataSerializer;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.jspecify.annotations.Nullable;

/**
 * What one region sends to many of its players at once, written down one time with a bit per receiver. A player's
 * connection queues a {@link Range} of the log in place of the packets, and its event loop picks out what is the player's.
 *
 * @implNote Anything else sent to a player ends the player's range first, and the next broadcast starts another behind it, so
 *     a player gets everything in the order it was sent. The log is only written by the thread that opened it, and what a
 *     range covers never changes.
 */
public final class BroadcastLog {
    private static final int MAX_FRAME_HEADER_BYTES = 4;
    static final int BLOCK = Long.SIZE; // entries
    private static final int INITIAL_ENTRIES = BLOCK;
    private static final int FEW = 8; // entries, up to which turning a block around isn't worth it
    private static final VarHandle ROWS = MethodHandles.arrayElementVarHandle(long[][].class);
    private static final int INITIAL_BYTES = 1024;
    // what every player is written the same bytes for, whatever its language
    private static final Set<EntityDataSerializer<?>> SHARED_VALUES = Set.of(
        EntityDataSerializers.BYTE, EntityDataSerializers.INT, EntityDataSerializers.LONG, EntityDataSerializers.FLOAT, EntityDataSerializers.BOOLEAN,
        EntityDataSerializers.POSE, EntityDataSerializers.ROTATIONS, EntityDataSerializers.BLOCK_POS, EntityDataSerializers.DIRECTION,
        EntityDataSerializers.VECTOR3, EntityDataSerializers.QUATERNION, EntityDataSerializers.VILLAGER_DATA, EntityDataSerializers.HUMANOID_ARM
    );

    private final ViewerSlots slots;
    private final ByteBuf scratch = Unpooled.buffer(256);
    private final List<ServerGamePacketListenerImpl> unflushed = new ArrayList<>(); // receivers nobody else will flush
    private @Nullable Range[] ranges = new Range[0]; // the range each slot still gets more in
    private long[] receiving = new long[0]; // the slots that have one
    private long[] audience = new long[0];
    private @Nullable Pages pages;
    private @Nullable Thread writer;
    private int threshold;

    public BroadcastLog(final ViewerSlots slots) {
        this.slots = slots;
    }

    /**
     * Opens the log for the current thread
     *
     * @param threshold
     *     the size connections compress packets from, negative for no compression
     *
     * @return {@code true} if it was closed and is this caller's to close, {@code false} otherwise
     */
    public boolean open(final int threshold) {
        if (this.writer != null) {
            return false;
        }

        this.threshold = threshold;
        this.writer = Thread.currentThread();
        return true;
    }

    /**
     * Closes the log, which ends every range
     */
    public void close() {
        this.release();
        this.writer = null;
    }

    /**
     * Ends every range, for what was sent so far to be written while the region goes on
     */
    public void release() {
        final Pages pages = this.pages;
        if (pages == null) {
            return;
        }

        for (int word = 0; word < this.receiving.length; ++word) {
            for (long left = this.receiving[word]; left != 0L; left &= left - 1L) {
                this.end(this.ranges[(word << 6) + Long.numberOfTrailingZeros(left)]);
            }
        }
        for (final ServerGamePacketListenerImpl listener : this.unflushed) {
            listener.connection.flushChannel();
        }

        this.unflushed.clear();
        this.pages = null;
    }

    /**
     * Gets a cleared word per slot, to mark the receivers of a packet in
     *
     * @param packet
     *     the packet
     *
     * @return the words, or {@code null} if the log isn't open for the current thread or doesn't take the packet
     */
    public long @Nullable [] audience(final Packet<?> packet) {
        if (this.writer == null || this.writer != Thread.currentThread()) {
            return null;
        }
        if (packet.isTerminal() || packet.hasFinishListener() || !packet.isReady() || packet.getExtraPackets() != null) {
            return null;
        }

        final int words = this.slots.words();
        if (this.audience.length != words) {
            this.release();
            this.ranges = new Range[words << 6];
            this.receiving = new long[words];
            this.audience = new long[words];
        } else {
            Arrays.fill(this.audience, 0L);
        }
        return this.audience;
    }

    /**
     * Ends the player's range, for a player that leaves
     *
     * @param slot
     *     the player's slot
     */
    public void leave(final int slot) {
        if (this.pages != null && slot < this.ranges.length && this.ranges[slot] != null) {
            this.end(this.ranges[slot]);
        }
    }

    /**
     * Sends the packet to everyone marked in its {@link #audience audience}
     *
     * @param packet
     *     the packet
     */
    public void send(final Packet<? super ClientGamePacketListener> packet) {
        Pages pages = this.pages;
        if (pages == null) {
            this.pages = pages = new Pages(this, this.writer, this.audience.length, this.threshold);
        } else if (pages.displaced) {
            this.settleDisplaced(pages);
        }

        List<ServerGamePacketListenerImpl> others = null;
        for (int word = 0; word < this.audience.length; ++word) {
            for (long starting = this.audience[word] & ~this.receiving[word]; starting != 0L; starting &= starting - 1L) {
                final int slot = (word << 6) + Long.numberOfTrailingZeros(starting);
                final ServerPlayer player = this.slots.player(slot);
                final ServerGamePacketListenerImpl listener = player == null ? null : player.connection;
                if (listener == null || !listener.canvas$takesBroadcasts) {
                    this.audience[word] &= ~(1L << slot);
                    if (listener != null) {
                        others = others == null ? new ArrayList<>() : others;
                        others.add(listener);
                    }
                } else if (listener.connection.isConnected()) {
                    this.start(pages, slot, listener);
                }
            }
        }

        pages.add(packet, this.audience, this.scratch);
        if (others != null) {
            for (final ServerGamePacketListenerImpl other : others) {
                other.send(packet);
            }
        }
    }

    /**
     * Gets if a player can be sent what is written for everyone. A plugin's own may do anything with what it is sent, while a
     * rate limit only concerns what a player sends.
     *
     * @param listener
     *     the player's listener
     *
     * @return {@code true} if it can, {@code false} if it has to be sent each packet
     */
    public static boolean takesBroadcasts(final ServerGamePacketListenerImpl listener) {
        final Class<?> connection = listener.connection.getClass();
        return listener.getClass() == ServerGamePacketListenerImpl.class && (connection == Connection.class || connection == RateKickingConnection.class)
            && !listener.connection.canvas$isWrapped();
    }

    private void start(final Pages pages, final int slot, final ServerGamePacketListenerImpl listener) {
        final Range range = new Range(pages, listener.connection, slot, pages.size);
        this.ranges[slot] = range;
        this.receiving[slot >>> 6] |= 1L << slot;
        if (!listener.canvas$flushesLater()) {
            this.unflushed.add(listener);
        }
        listener.connection.canvas$startBroadcasts(range);
    }

    /**
     * Ends the range, so that what is sent next to its player comes after it
     *
     * @param range
     *     the range
     */
    private void end(final Range range) {
        final Pages pages = range.pages;
        this.ranges[range.slot] = null;
        this.receiving[range.slot >>> 6] &= ~(1L << range.slot);

        // another thread may have ended it earlier, what was sent since is the player's too
        final int to = range.end();
        range.connection.canvas$endBroadcasts(); // only now, or what another thread sends could wait behind it
        if (to < pages.size) {
            range.connection.canvas$queueBroadcasts(new Range(pages, range.connection, range.slot, to, pages.size));
        }
    }

    private void settleDisplaced(final Pages pages) {
        pages.displaced = false;
        for (Range range = pages.displacedRanges.poll(); range != null; range = pages.displacedRanges.poll()) {
            if (this.ranges[range.slot] == range) {
                this.end(range);
            }
        }
    }

    private static boolean sharesBytes(final Packet<?> packet) {
        return switch (packet) {
            case ClientboundMoveEntityPacket _, ClientboundEntityPositionSyncPacket _, ClientboundRotateHeadPacket _, ClientboundSetEntityMotionPacket _,
                 ClientboundAnimatePacket _, ClientboundEntityEventPacket _, ClientboundHurtAnimationPacket _, ClientboundDamageEventPacket _,
                 ClientboundSetPassengersPacket _, ClientboundTakeItemEntityPacket _, ClientboundMoveMinecartPacket _, ClientboundProjectilePowerPacket _,
                 ClientboundSetEntityLinkPacket _, ClientboundUpdateAttributesPacket _, ClientboundSoundPacket _, ClientboundSoundEntityPacket _,
                 ClientboundLevelEventPacket _, ClientboundBlockEventPacket _, ClientboundBlockDestructionPacket _, ClientboundTrackedWaypointPacket _ -> true;
            case ClientboundSetEntityDataPacket data -> {
                for (final SynchedEntityData.DataValue<?> value : data.packedItems()) {
                    if (!SHARED_VALUES.contains(value.serializer())) {
                        yield false;
                    }
                }
                yield true;
            }
            default -> false;
        };
    }

    /**
     * The log itself: per entry the packet, its receivers and, if every receiver gets the same ones, its bytes with the length
     * in front.
     */
    static final class Pages {
        final BroadcastLog log;
        final Thread writer;
        final int words;
        final int threshold;
        final Queue<Range> displacedRanges = new ConcurrentLinkedQueue<>();
        volatile boolean displaced;
        volatile int size; // read before the arrays, which then hold that many entries
        volatile Packet<?>[] packets;
        volatile long[][] receivers; // per block: per entry, the slots that receive it
        volatile long[][] rows; // per full block and word of slots: per slot, the entries it receives
        volatile int[] ends;
        volatile byte[] bytes;

        Pages(final BroadcastLog log, final Thread writer, final int words, final int threshold) {
            this.log = log;
            this.writer = writer;
            this.words = words;
            this.threshold = threshold;
            this.packets = new Packet<?>[INITIAL_ENTRIES];
            this.receivers = new long[INITIAL_ENTRIES / BLOCK][];
            this.rows = new long[words][];
            this.ends = new int[INITIAL_ENTRIES];
            this.bytes = new byte[INITIAL_BYTES];
        }

        private int byteSize() {
            return this.size == 0 ? 0 : this.ends[this.size - 1];
        }

        void add(final Packet<? super ClientGamePacketListener> packet, final long[] audience, final ByteBuf scratch) {
            final int entry = this.size;
            if (entry == this.packets.length) {
                final int capacity = entry << 1;
                this.packets = Arrays.copyOf(this.packets, capacity);
                this.receivers = Arrays.copyOf(this.receivers, capacity / BLOCK);
                this.rows = Arrays.copyOf(this.rows, capacity / BLOCK * this.words);
                this.ends = Arrays.copyOf(this.ends, capacity);
            }

            this.packets[entry] = packet;
            final int index = entry % BLOCK * this.words;
            if (index == 0) {
                this.receivers[entry / BLOCK] = new long[BLOCK * this.words];
            }
            System.arraycopy(audience, 0, this.receivers[entry / BLOCK], index, this.words);
            this.ends[entry] = this.write(packet, this.byteSize(), scratch);
            this.size = entry + 1;
        }

        /**
         * Gets which entries of one block the slot receives
         *
         * @param slot
         *     the slot
         * @param from
         *     the first entry to look at
         * @param to
         *     the entry to stop before, in the same block or the first of the next
         *
         * @return a bit per entry of the block
         */
        long received(final int slot, final int from, final int to) {
            final int size = this.size;
            final int block = from / BLOCK;
            final int word = slot >>> 6;
            if (to - from <= FEW || size < (block + 1) * BLOCK) {
                final long[] receivers = this.receivers[block];
                long received = 0L;
                for (int entry = from, index = from % BLOCK * this.words + word; entry < to; ++entry, index += this.words) {
                    received |= (receivers[index] >>> slot & 1L) << entry;
                }
                return received;
            }

            final long[][] rows = this.rows;
            final int index = block * this.words + word;
            long[] turned = (long[]) ROWS.getAcquire(rows, index);
            if (turned == null) {
                // two event loops may both do this, for the same result
                turned = this.turn(block, word);
                ROWS.setRelease(rows, index, turned);
            }
            return turned[slot & Long.SIZE - 1] & -1L << from & -1L >>> -to;
        }

        // turns a square of bits around its diagonal, halves first
        private long[] turn(final int block, final int word) {
            final long[] receivers = this.receivers[block];
            final long[] square = new long[Long.SIZE];
            for (int row = 0, index = word; row < Long.SIZE; ++row, index += this.words) {
                square[row] = receivers[index];
            }

            long mask = 0x00000000FFFFFFFFL;
            for (int half = Long.SIZE >> 1; half != 0; half >>= 1, mask ^= mask << half) {
                for (int row = 0; row < Long.SIZE; row = (row | half) + 1 & ~half) {
                    final long swapped = (square[row] >>> half ^ square[row | half]) & mask;
                    square[row] ^= swapped << half;
                    square[row | half] ^= swapped;
                }
            }
            return square;
        }

        private int write(final Packet<? super ClientGamePacketListener> packet, final int start, final ByteBuf scratch) {
            if (!sharesBytes(packet)) {
                return start;
            }

            scratch.clear();
            try {
                MinecraftServer.getServer().canvas$clientboundPlayProtocol().codec().encode(scratch, packet);
            } catch (final RuntimeException ignored) {
                // left to each connection, which knows what to do with a packet it can't write
                return start;
            }

            final int length = scratch.readableBytes();
            final boolean compresses = this.threshold >= 0;
            if (compresses && length >= this.threshold) {
                return start;
            }

            final int most = start + MAX_FRAME_HEADER_BYTES + length;
            if (most > this.bytes.length) {
                this.bytes = Arrays.copyOf(this.bytes, Math.max(most, this.bytes.length << 1));
            }

            final byte[] bytes = this.bytes;
            int index = start;
            int frame = compresses ? length + 1 : length;
            for (; (frame & ~0x7F) != 0; frame >>>= 7) {
                bytes[index++] = (byte) (frame & 0x7F | 0x80);
            }
            bytes[index++] = (byte) frame;
            if (compresses) {
                bytes[index++] = 0;
            }
            scratch.readBytes(bytes, index, length);
            return index + length;
        }
    }

    /**
     * The part of a log that sits at one place in a player's send queue.
     */
    public static final class Range {
        private static final VarHandle TO;

        static {
            try {
                TO = MethodHandles.lookup().findVarHandle(Range.class, "to", int.class);
            } catch (final ReflectiveOperationException exception) {
                throw new ExceptionInInitializerError(exception);
            }
        }

        private static final int UNENDED = -1;

        final Pages pages;
        final Connection connection;
        final int slot;
        final int from;
        private volatile int to;

        Range(final Pages pages, final Connection connection, final int slot, final int from) {
            this(pages, connection, slot, from, UNENDED);
        }

        private Range(final Pages pages, final Connection connection, final int slot, final int from, final int to) {
            this.pages = pages;
            this.connection = connection;
            this.slot = slot;
            this.from = from;
            this.to = to;
        }

        /**
         * Gets the size connections compress from, which the range is written for
         *
         * @return the size, negative where they don't
         */
        public int threshold() {
            return this.pages.threshold;
        }

        /**
         * Gets if the range gets no more, so that it can be written
         *
         * @return {@code true} if it doesn't, {@code false} if it still may
         */
        public boolean isEnded() {
            return this.to != UNENDED;
        }

        /**
         * Ends the range where the log is now, unless it was ended before
         *
         * @return the entry it ends before
         */
        int end() {
            final int to = this.to;
            if (to != UNENDED) {
                return to;
            }

            final int size = this.pages.size;
            return TO.compareAndSet(this, UNENDED, size) ? size : this.to;
        }

        /**
         * Ends the range if the log is the current thread's, so that what is queued next comes after it
         */
        public void giveWay() {
            if (Thread.currentThread() == this.pages.writer) {
                this.pages.log.end(this);
            }
        }

        /**
         * Ends the range for it to be written now, and leaves a note for the writer to start another
         */
        public void displace() {
            if (this.to != UNENDED) {
                return;
            }

            this.end();
            this.pages.displacedRanges.add(this);
            this.pages.displaced = true;
        }
    }
}
