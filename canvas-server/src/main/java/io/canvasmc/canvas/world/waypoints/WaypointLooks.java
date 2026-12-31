package io.canvasmc.canvas.world.waypoints;

import java.util.Arrays;
import net.minecraft.network.protocol.game.ClientboundTrackedWaypointPacket;
import org.jspecify.annotations.Nullable;

/**
 * What is to be done about the transmitters of one page for some receivers, one receiver after the other. It is worked out by
 * whoever has the time, and carried out by the region's thread.
 */
public final class WaypointLooks {
    static final int LOOK = 0; // it has to be looked at by the region's thread
    static final int FOLLOW = 1; // it came to another block
    static final int REST = 2; // nothing until the limit, steps or tick are reached
    static final int TELL = 3; // the packet, and then nothing until the limit or steps are reached
    private static final int INTS = 4;
    private static final int KIND_SHIFT = 16;
    private static final int INITIAL_SIZE = 32;

    private int[] looks = new int[INITIAL_SIZE * INTS];
    private @Nullable ClientboundTrackedWaypointPacket[] packets = new ClientboundTrackedWaypointPacket[INITIAL_SIZE];
    private int[] ends = new int[INITIAL_SIZE];
    private int size;
    private int receivers;

    public void clear() {
        this.size = 0;
        this.receivers = 0;
    }

    /**
     * Ends what is to be done for one receiver, what is added from then on is for the next
     */
    void endReceiver() {
        if (this.receivers == this.ends.length) {
            this.ends = Arrays.copyOf(this.ends, this.receivers << 1);
        }
        this.ends[this.receivers++] = this.size;
    }

    int start(final int receiver) {
        return receiver == 0 ? 0 : this.ends[receiver - 1];
    }

    int end(final int receiver) {
        return this.ends[receiver];
    }

    void look(final int index) {
        this.add(LOOK, index, 0, 0, 0);
    }

    void follow(final int index) {
        this.add(FOLLOW, index, 0, 0, 0);
    }

    void rest(final int index, final int limit, final int steps, final int tick) {
        this.add(REST, index, limit, steps, tick);
    }

    void tell(final int index, final int limit, final int steps, final int angle, final ClientboundTrackedWaypointPacket packet) {
        final int look = this.add(TELL, index, limit, steps, angle);
        if (look >= this.packets.length) {
            this.packets = Arrays.copyOf(this.packets, this.looks.length / INTS);
        }
        this.packets[look] = packet;
    }

    private int add(final int kind, final int index, final int limit, final int steps, final int last) {
        final int at = this.size * INTS;
        if (at == this.looks.length) {
            this.looks = Arrays.copyOf(this.looks, at << 1);
        }

        this.looks[at] = kind << KIND_SHIFT | index;
        this.looks[at + 1] = limit;
        this.looks[at + 2] = steps;
        this.looks[at + 3] = last;
        return this.size++;
    }

    int kind(final int look) {
        return this.looks[look * INTS] >>> KIND_SHIFT;
    }

    int index(final int look) {
        return this.looks[look * INTS] & (1 << KIND_SHIFT) - 1;
    }

    int limit(final int look) {
        return this.looks[look * INTS + 1];
    }

    int steps(final int look) {
        return this.looks[look * INTS + 2];
    }

    int tick(final int look) {
        return this.looks[look * INTS + 3];
    }

    int angle(final int look) {
        return this.looks[look * INTS + 3];
    }

    ClientboundTrackedWaypointPacket takePacket(final int look) {
        final ClientboundTrackedWaypointPacket packet = this.packets[look];
        this.packets[look] = null;
        return packet;
    }
}
