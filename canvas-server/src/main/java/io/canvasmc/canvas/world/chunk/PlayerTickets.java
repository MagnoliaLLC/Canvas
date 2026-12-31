package io.canvasmc.canvas.world.chunk;

import ca.spottedleaf.moonrise.patches.chunk_system.player.RegionizedPlayerChunkLoader;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkHolderManager;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayDeque;
import java.util.Iterator;
import net.minecraft.server.level.Ticket;
import net.minecraft.server.level.TicketType;

/**
 * The tickets of one chunk that its players hold, found by player instead of in order: the one for as long as the chunk is
 * in their distance, and the delayed one that keeps it for a while after.
 * <p>
 * Everyone near a chunk holds one. Apart from the chunk's other tickets, a crowd neither has to be passed to expire a
 * ticket, nor moved to make room for whoever comes or goes. All delayed tickets are held for the same time, so the first
 * one added is the first one due.
 * <p>
 * Guarded by the ticket lock covering the chunk, only {@link #copyTo} may be used without it.
 */
public final class PlayerTickets {

    private static final int LOWEST_LEVEL = ChunkHolderManager.ENTITY_TICKING_TICKET_LEVEL;
    private static final int LEVEL_BITS = 6;

    private final Table table;
    private final int[] countByLevel;
    private int heldLevels;
    // in the order they were added, along with those removed or replaced since
    private final ArrayDeque<Ticket<?>> delayed;
    private int delayedCount;
    private long delay;
    private boolean dueInOrder = true;

    public PlayerTickets() {
        this.table = new Table();
        this.countByLevel = new int[ChunkHolderManager.MAX_TICKET_LEVEL - LOWEST_LEVEL + 1];
        this.delayed = new ArrayDeque<>(1);
    }

    private PlayerTickets(final PlayerTickets copied) {
        this.table = copied.table.clone();
        this.countByLevel = copied.countByLevel.clone();
        this.heldLevels = copied.heldLevels;
        this.delayed = copied.delayed.clone();
        this.delayedCount = copied.delayedCount;
        this.delay = copied.delay;
        this.dueInOrder = copied.dueInOrder;
    }

    /**
     * Returns whether the ticket belongs in here, which is the same for every ticket it equals.
     */
    public static boolean holds(final Ticket<?> ticket) {
        final TicketType<?> type = ticket.getType();
        return (type == RegionizedPlayerChunkLoader.PLAYER_TICKET || type == RegionizedPlayerChunkLoader.PLAYER_TICKET_DELAYED)
            && ticket.getTicketLevel() >= LOWEST_LEVEL;
    }

    private static boolean isDelayed(final Ticket<?> ticket) {
        return ticket.getType() == RegionizedPlayerChunkLoader.PLAYER_TICKET_DELAYED;
    }

    private static long key(final Ticket<?> ticket) {
        return ((Long) ticket.getIdentifier() << 1 | (isDelayed(ticket) ? 1L : 0L)) << LEVEL_BITS | ticket.getTicketLevel();
    }

    /**
     * Puts the ticket in place of the one it equals and returns that one, or adds it and returns {@code null}. A delayed
     * ticket still has to hold its delay, it is only stamped after.
     */
    public Ticket<?> put(final Ticket<?> ticket) {
        final Ticket<?> replaced = this.table.put(key(ticket), ticket);
        if (isDelayed(ticket)) {
            this.queue(ticket, replaced == null);
        }
        if (replaced == null) {
            final int level = ticket.getTicketLevel() - LOWEST_LEVEL;
            if (this.countByLevel[level]++ == 0) {
                this.heldLevels |= 1 << level;
            }
        }
        return replaced;
    }

    private void queue(final Ticket<?> ticket, final boolean added) {
        final long delay = ticket.moonrise$getRemoveDelay();
        if (this.delayed.isEmpty()) {
            this.dueInOrder = true;
        } else if (delay != this.delay) {
            this.dueInOrder = false;
        }
        this.delay = delay;
        this.delayed.addLast(ticket);
        if (added) {
            ++this.delayedCount;
        }
    }

    public boolean contains(final Ticket<?> ticket) {
        return this.table.containsKey(key(ticket));
    }

    /**
     * Removes the ticket the given one equals and returns it, or {@code null} if there is none.
     */
    public Ticket<?> remove(final Ticket<?> ticket) {
        final Ticket<?> removed = this.table.remove(key(ticket));
        if (removed != null) {
            final int level = ticket.getTicketLevel() - LOWEST_LEVEL;
            if (--this.countByLevel[level] == 0) {
                this.heldLevels &= ~(1 << level);
            }
            if (isDelayed(ticket) && --this.delayedCount == 0) {
                this.delayed.clear();
            }
        }
        return removed;
    }

    /**
     * Removes the delayed tickets due by the counted ticks into the start of the array and returns how many those are.
     * Called during the sweep of the chunk, which is told when the next one is due.
     */
    public int expireInto(final Ticket<?>[] array, final long elapsed, final SectionTicketExpiry expiry) {
        int expired = 0;
        for (final Iterator<Ticket<?>> tickets = this.delayed.iterator(); tickets.hasNext(); ) {
            final Ticket<?> ticket = tickets.next();
            if (this.table.get(key(ticket)) == ticket) {
                if (!ChunkHolderManager.tickTicket(ticket, elapsed, expiry)) {
                    if (this.dueInOrder) {
                        break;
                    }
                    continue;
                }
                array[expired++] = ticket;
            }
            tickets.remove();
        }
        for (int i = 0; i < expired; ++i) {
            this.remove(array[i]);
        }
        return expired;
    }

    public int size() {
        return this.table.size();
    }

    public int delayedCount() {
        return this.delayedCount;
    }

    /**
     * Returns the lowest level of the tickets, or {@link Integer#MAX_VALUE} without any.
     */
    public int level() {
        return this.heldLevels == 0 ? Integer.MAX_VALUE : LOWEST_LEVEL + Integer.numberOfTrailingZeros(this.heldLevels);
    }

    public PlayerTickets copy() {
        return new PlayerTickets(this);
    }

    /**
     * Copies the tickets to the array from the index on, in no order and as far as they fit, and returns the index after
     * the last. Without the ticket lock it may miss tickets or copy one twice, but it never fails.
     */
    public int copyTo(final Ticket<?>[] array, final int from) {
        return this.table.copyTo(array, from);
    }

    private static final class Table extends Long2ObjectOpenHashMap<Ticket<?>> {

        private Table() {
            super(2);
        }

        @Override
        public Table clone() {
            return (Table) super.clone();
        }

        private int copyTo(final Ticket<?>[] array, final int from) {
            int index = from;
            for (final Object ticket : (Object[]) this.value) {
                if (ticket != null && index < array.length) {
                    array[index++] = (Ticket<?>) ticket;
                }
            }
            return index;
        }
    }
}
