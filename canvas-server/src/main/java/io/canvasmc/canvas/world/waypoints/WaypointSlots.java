package io.canvasmc.canvas.world.waypoints;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.waypoints.Waypoint;
import net.minecraft.world.waypoints.WaypointTransmitter;
import org.jspecify.annotations.Nullable;

/**
 * The waypoint transmitters of a level, each in a slot that counts how far its transmitter has moved. Whatever isn't movement
 * is written to a list of changes that every {@link WaypointReceiver} follows on its own.
 *
 * @implNote A transmitter writes its position before its count, and a receiver reads the count before the position, so a
 *     receiver may only ever count a move twice.
 */
public final class WaypointSlots {
    static final int PAGE_BITS = 9;
    static final int PAGE_SIZE = 1 << PAGE_BITS;
    static final int UNITS_PER_BLOCK = 256;
    private static final double LONGEST_MOVE = 1024.0; // a longer one is a change
    private static final int CHANGES = 1024;
    private static final VarHandle TRANSMITTER = MethodHandles.arrayElementVarHandle(LivingEntity[].class);
    private static final VarHandle TRAVELLED = MethodHandles.arrayElementVarHandle(int[].class);

    private volatile Page[] pages = new Page[0];
    private final IntArrayList free = new IntArrayList();
    private final AtomicLongArray changes = new AtomicLongArray(CHANGES); // the number of the change, the slot and whether to show it anew
    private final AtomicLong nextChange = new AtomicLong(CHANGES);

    /**
     * Converts a distance to the unit movement is counted in, rounded up
     *
     * @param distance
     *     the distance in blocks
     *
     * @return the distance in units
     */
    static int units(final double distance) {
        return Mth.ceil(distance * UNITS_PER_BLOCK);
    }

    /**
     * Whether a move is too long to be counted
     *
     * @param distance
     *     the distance in blocks
     *
     * @return {@code true} if everything should be looked at again instead, {@code false} otherwise
     */
    static boolean isJump(final double distance) {
        return !(distance <= LONGEST_MOVE);
    }

    /**
     * Gives the transmitter a slot, or has every receiver look at it again if it has one
     *
     * @param transmitter
     *     the transmitter, on its own thread
     */
    public void add(final LivingEntity transmitter) {
        final int held = transmitter.canvas$waypointSlot;
        if (this.holds(held, transmitter)) {
            this.changed(held, false);
            return;
        }

        final int slot;
        synchronized (this.free) {
            if (this.free.isEmpty()) {
                final Page[] grown = Arrays.copyOf(this.pages, this.pages.length + 1);
                grown[grown.length - 1] = new Page();
                this.pages = grown;
                for (int index = PAGE_SIZE - 1; index >= 0; --index) {
                    this.free.add((grown.length - 1 << PAGE_BITS) + index);
                }
            }
            slot = this.free.popInt();
        }

        TRANSMITTER.setRelease(this.pages[slot >>> PAGE_BITS].transmitters, slot & PAGE_SIZE - 1, transmitter);
        transmitter.canvas$waypointSlot = slot;
        this.changed(slot, true);
    }

    /**
     * Takes the transmitter's slot from it, if it has one
     *
     * @param transmitter
     *     the transmitter, on its own thread
     */
    public void remove(final LivingEntity transmitter) {
        final int slot = transmitter.canvas$waypointSlot;
        if (!this.holds(slot, transmitter)) {
            return;
        }

        transmitter.canvas$waypointSlot = -1;
        TRANSMITTER.setRelease(this.pages[slot >>> PAGE_BITS].transmitters, slot & PAGE_SIZE - 1, null);
        this.changed(slot, false);
        synchronized (this.free) {
            this.free.add(slot);
        }
    }

    /**
     * Counts a move of the transmitter
     *
     * @param transmitter
     *     the transmitter, on its own thread and already at its new position
     * @param distance
     *     how far it moved
     * @param steps
     *     how many blocks away the block it is in is from the one before
     */
    public void moved(final LivingEntity transmitter, final double distance, final int steps) {
        final int slot = transmitter.canvas$waypointSlot;
        if (!this.holds(slot, transmitter)) {
            return;
        }

        final Page page = this.pages[slot >>> PAGE_BITS];
        final int[] travelled = page.travelled;
        final int index = slot & PAGE_SIZE - 1;
        if (steps > 0) {
            TRAVELLED.setRelease(page.steps, index, page.steps[index] + steps);
        }
        if (isJump(distance)) {
            this.changed(slot, false);
            return;
        }

        TRAVELLED.setRelease(travelled, index, travelled[index] + units(distance));
    }

    /**
     * Has every receiver look at the transmitter again
     *
     * @param transmitter
     *     the transmitter
     * @param anew
     *     whether to show it as if it wasn't shown yet
     */
    public void changed(final LivingEntity transmitter, final boolean anew) {
        final int slot = transmitter.canvas$waypointSlot;
        if (this.holds(slot, transmitter)) {
            this.changed(slot, anew);
        }
    }

    private void changed(final int slot, final boolean anew) {
        final long change = this.nextChange.getAndIncrement();
        this.changes.accumulateAndGet((int) (change & CHANGES - 1), change << 32 | (long) slot << 1 | (anew ? 1L : 0L), WaypointSlots::later);
    }

    // a thread may be held up for so long that others were all the way round and wrote over it already
    static long later(final long written, final long change) {
        return (int) (written >>> 32) - (int) (change >>> 32) > 0 ? written : change;
    }

    boolean holds(final int slot, final LivingEntity transmitter) {
        return slot >= 0 && slot >>> PAGE_BITS < this.pages.length && this.transmitter(slot) == transmitter;
    }

    @Nullable LivingEntity transmitter(final int slot) {
        return (LivingEntity) TRANSMITTER.getAcquire(this.pages[slot >>> PAGE_BITS].transmitters, slot & PAGE_SIZE - 1);
    }

    int travelled(final int slot) {
        return (int) TRAVELLED.getAcquire(this.pages[slot >>> PAGE_BITS].travelled, slot & PAGE_SIZE - 1);
    }

    int[] travelledIn(final int page) {
        return this.pages[page].travelled;
    }

    int steps(final int slot) {
        return (int) TRAVELLED.getAcquire(this.pages[slot >>> PAGE_BITS].steps, slot & PAGE_SIZE - 1);
    }

    int[] stepsIn(final int page) {
        return this.pages[page].steps;
    }

    public int pages() {
        return this.pages.length;
    }

    /**
     * Gets the icon the transmitter has this tick, for what is only moved, as that keeps the one it was shown with
     *
     * @param slot
     *     the transmitter's slot
     * @param transmitter
     *     the transmitter
     *
     * @return the icon
     */
    Waypoint.Icon icon(final int slot, final LivingEntity transmitter) {
        final @Nullable Drawn[] icons = this.pages[slot >>> PAGE_BITS].icons;
        final Drawn last = icons[slot & PAGE_SIZE - 1];
        if (last != null && last.transmitter == transmitter.getId() && last.tick == transmitter.tickCount) {
            return last.icon;
        }

        final Waypoint.Icon icon = WaypointReceiver.icon(transmitter);
        icons[slot & PAGE_SIZE - 1] = new Drawn(icon, transmitter.getId(), transmitter.tickCount);
        return icon;
    }

    /**
     * Gets the number the next change will have
     */
    long nextChange() {
        return this.nextChange.get();
    }

    /**
     * Reads a change
     *
     * @param change
     *     the change's number
     *
     * @return its slot shifted by one with the lowest bit set if it is to be shown anew, {@code -1} if it isn't written yet, or
     *     {@code -2} if it is too long ago
     */
    int change(final long change) {
        final long written = this.changes.getAcquire((int) (change & CHANGES - 1));
        final int ahead = (int) (written >>> 32) - (int) change;
        return ahead == 0 ? (int) written : ahead < 0 ? -1 : -2;
    }

    /**
     * Gets every transmitter
     *
     * @return the transmitters, as a copy
     */
    public Set<WaypointTransmitter> transmitters() {
        final Set<WaypointTransmitter> transmitters = new LinkedHashSet<>();
        for (int slot = 0, end = this.pages() << PAGE_BITS; slot < end; ++slot) {
            final LivingEntity transmitter = this.transmitter(slot);
            if (transmitter != null) {
                transmitters.add(transmitter);
            }
        }
        return transmitters;
    }

    private static final class Page {
        private final @Nullable LivingEntity[] transmitters = new LivingEntity[PAGE_SIZE];
        private final int[] travelled = new int[PAGE_SIZE];
        private final int[] steps = new int[PAGE_SIZE]; // how many blocks the transmitter came past
        private final @Nullable Drawn[] icons = new Drawn[PAGE_SIZE];
    }

    // read by any region, so it can't change
    private record Drawn(Waypoint.Icon icon, int transmitter, int tick) {
    }
}
