package io.canvasmc.canvas.world.chunk;

import ca.spottedleaf.moonrise.patches.chunk_system.ticket.ChunkSystemTicket;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import net.minecraft.server.level.Ticket;

/**
 * The timed chunk tickets of one region section, swept only on the tick one of them is due and only at the chunks that
 * have a due one.
 * <p>
 * A timed ticket's remove delay is kept as a stamp: the ticks it has left plus the ticks this section had counted when
 * the ticket was stamped. The region owning the section counts one tick for each tick of its own, so a ticket whose
 * stamp was counted leaves on the tick the countdown of one per tick removed it, and nothing else about it changes
 * until then. A chunk's due tick is never later than the smallest stamp of its tickets, and the section's never later
 * than its chunks'. A ticket saved with the world (a portal ticket) keeps its chunk swept every tick.
 * <p>
 * Only the region owning the section counts ticks. A tick on which a ticket is due is counted under the ticket lock
 * covering the section, together with its sweep, so nothing done under that lock ever sees a ticket the countdown has
 * already removed. A tick on which none is due is counted without the lock; a ticket another thread stamps while it is
 * counted is then either counted on that tick, or, when it has a single tick left, removed on the next one and read
 * as having that tick left until then, as if it had been added just after that tick's sweep. Both are orders the
 * countdown of one per tick allowed. The chunk counts, the stamps, the chunks' due ticks and the sweep's working state
 * are guarded by the ticket lock.
 */
public final class SectionTicketExpiry {

    /**
     * The number of timed tickets at each chunk of the section that has any.
     */
    public final Long2IntOpenHashMap chunkToExpireCount = new Long2IntOpenHashMap();
    private final Long2LongOpenHashMap chunkToDue = new Long2LongOpenHashMap();
    private volatile long elapsed;
    private volatile long due = Long.MAX_VALUE;
    private long sweepDue;
    private long chunkDue;

    public SectionTicketExpiry() {
        this.chunkToDue.defaultReturnValue(Long.MAX_VALUE);
    }

    /**
     * Returns whether a ticket of this section is due on the tick the owning region is about to count. Counts nothing.
     */
    public boolean dueThisTick() {
        return this.elapsed + 1L >= this.due;
    }

    /**
     * Counts a tick of the owning region on which no ticket is due. Called by the owning region, without the lock.
     */
    public void countIdleTick() {
        this.elapsed = this.elapsed + 1L;
    }

    /**
     * Returns the ticks a timed ticket of this section has left, as the countdown of one per tick would hold it: never
     * less than one, as a ticket still held has at least one. Called under the ticket lock.
     */
    public long ticksLeft(final Ticket ticket) {
        return Math.max(1L, ((ChunkSystemTicket<?>)(Object)ticket).moonrise$getRemoveDelay() - this.elapsed);
    }

    /**
     * Stamps a timed ticket entering the section at the chunk with the ticks it has left. Called under the ticket lock.
     */
    public void stamp(final Ticket ticket, final long chunkKey, final long ticksLeft) {
        final long counted = this.elapsed;
        final long stamp = ticksLeft + counted;
        ((ChunkSystemTicket<?>)(Object)ticket).moonrise$setRemoveDelay(stamp);
        final long dueAt = ticket.getType().persist() ? counted + 1L : stamp;
        if (dueAt < this.chunkToDue.get(chunkKey)) {
            this.chunkToDue.put(chunkKey, dueAt);
        }
        if (dueAt < this.due) {
            this.due = dueAt;
        }
    }

    /**
     * Forgets the due tick of a chunk that has no timed ticket left. Called under the ticket lock.
     */
    public void forget(final long chunkKey) {
        this.chunkToDue.remove(chunkKey);
    }

    /**
     * Counts a tick of the owning region on which a ticket is due and starts its sweep, returning the ticks counted: a
     * ticket whose stamp is not above them is due. Called by the owning region under the ticket lock.
     */
    public long beginSweep() {
        final long counted = this.elapsed + 1L;
        this.elapsed = counted;
        this.sweepDue = Long.MAX_VALUE;
        return counted;
    }

    /**
     * Starts the sweep of a chunk's tickets, to be ended with {@link #endChunk}, or returns {@code false} if none of
     * them is due. Called under the ticket lock.
     */
    public boolean beginChunk(final long chunkKey) {
        final long dueAt = this.chunkToDue.get(chunkKey);
        if (dueAt > this.elapsed) {
            this.sweepDue = Math.min(this.sweepDue, dueAt);
            return false;
        }
        this.chunkDue = Long.MAX_VALUE;
        return true;
    }

    /**
     * Notes a timed ticket with the given stamp that the sweep of its chunk kept. Called under the ticket lock.
     */
    public void keep(final Ticket ticket, final long stamp) {
        this.chunkDue = Math.min(this.chunkDue, ticket.getType().persist() ? this.elapsed + 1L : stamp);
    }

    /**
     * Ends the sweep of a chunk's tickets: it is due again at the smallest stamp kept. Called under the ticket lock.
     */
    public void endChunk(final long chunkKey) {
        this.chunkToDue.put(chunkKey, this.chunkDue);
        this.sweepDue = Math.min(this.sweepDue, this.chunkDue);
    }

    /**
     * Ends a sweep: the next one is due with the first of the chunks. Called under the ticket lock.
     */
    public void endSweep() {
        this.due = this.sweepDue;
    }
}
