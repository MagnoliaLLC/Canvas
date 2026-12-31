package io.canvasmc.canvas.network;

import it.unimi.dsi.fastutil.longs.LongHeaps;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Those packets wait from, the one whose next packet arrived first in front.
 *
 * @param <S>
 *     what a packet comes from
 *
 * @implNote Each is a single number that has when its packet arrived in front of its place, so nothing of the others is read to
 *     find the next one. Packets that wait for longer than {@link #MAX_AGE} count as that old.
 */
public final class PacketSources<S> {
    private static final int PLACE_BITS = 20;
    private static final long PLACE_MASK = (1L << PLACE_BITS) - 1L;
    /** In nanoseconds, more than two hours */
    static final long MAX_AGE = (1L << Long.SIZE - 1 - PLACE_BITS) - 1L;

    private final List<S> sources = new ArrayList<>();
    private long[] order = new long[16]; // a heap
    private int waiting;
    private long now;

    /**
     * Starts anew
     *
     * @param now
     *     the current time in nanoseconds, no packet that is looked at arrived later
     */
    public void start(final long now) {
        this.sources.clear();
        this.waiting = 0;
        this.now = now;
    }

    /**
     * Gets if packets wait from nobody anymore
     *
     * @return {@code true} if they don't, {@code false} otherwise
     */
    public boolean isEmpty() {
        return this.waiting == 0;
    }

    /**
     * Adds one
     *
     * @param source
     *     the source
     * @param arrivalNanos
     *     when its next packet arrived
     */
    public void add(final S source, final long arrivalNanos) {
        if (this.waiting == this.order.length) {
            this.order = Arrays.copyOf(this.order, this.waiting << 1);
        }

        this.order[this.waiting] = this.numberOf(arrivalNanos, this.sources.size());
        this.sources.add(source);
        LongHeaps.upHeap(this.order, ++this.waiting, this.waiting - 1, null);
    }

    /**
     * Gets the one whose next packet arrived first
     *
     * @return the source
     */
    public S first() {
        return this.sources.get(this.placeOfFirst());
    }

    /**
     * Changes when the next packet of the {@link #first first} one arrived, which may put another one in front
     *
     * @param arrivalNanos
     *     when it arrived
     */
    public void updateFirst(final long arrivalNanos) {
        this.order[0] = this.numberOf(arrivalNanos, this.placeOfFirst());
        LongHeaps.downHeap(this.order, this.waiting, 0, null);
    }

    /**
     * Removes the {@link #first first} one
     *
     * @return the removed source
     */
    public S removeFirst() {
        final S first = this.first();
        this.order[0] = this.order[--this.waiting];
        if (this.waiting != 0) {
            LongHeaps.downHeap(this.order, this.waiting, 0, null);
        } else {
            this.sources.clear();
        }
        return first;
    }

    private int placeOfFirst() {
        return (int) (this.order[0] & PLACE_MASK);
    }

    private long numberOf(final long arrivalNanos, final int place) {
        return MAX_AGE - Math.clamp(this.now - arrivalNanos, 0L, MAX_AGE) << PLACE_BITS | place;
    }
}
