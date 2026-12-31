package io.canvasmc.canvas.world.chunk;

import ca.spottedleaf.moonrise.patches.chunk_system.player.RegionizedPlayerChunkLoader;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkHolderManager;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.server.level.Ticket;

/**
 * The tickets of one chunk that players hold for as long as it is in their distance, found by player instead of in order.
 * <p>
 * Everyone near a chunk holds one, and it never expires on its own. Apart from the chunk's other tickets, a crowd neither
 * has to be passed to expire one of those, nor moved to make room for whoever comes or goes.
 * <p>
 * Guarded by the ticket lock covering the chunk, only {@link #copyTo} may be used without it.
 */
public final class PlayerTickets {

    private static final int LOWEST_LEVEL = ChunkHolderManager.ENTITY_TICKING_TICKET_LEVEL;
    private static final int LEVEL_BITS = 6;

    private final Table table;
    private final int[] countByLevel;
    private int heldLevels;

    public PlayerTickets() {
        this.table = new Table();
        this.countByLevel = new int[ChunkHolderManager.MAX_TICKET_LEVEL - LOWEST_LEVEL + 1];
    }

    private PlayerTickets(final PlayerTickets copied) {
        this.table = copied.table.clone();
        this.countByLevel = copied.countByLevel.clone();
        this.heldLevels = copied.heldLevels;
    }

    /**
     * Returns whether the ticket belongs in here, which is the same for every ticket it equals.
     */
    public static boolean holds(final Ticket<?> ticket) {
        return ticket.getType() == RegionizedPlayerChunkLoader.PLAYER_TICKET && ticket.getTicketLevel() >= LOWEST_LEVEL;
    }

    private static long key(final Ticket<?> ticket) {
        return (Long) ticket.getIdentifier() << LEVEL_BITS | ticket.getTicketLevel();
    }

    /**
     * Puts the ticket in place of the one it equals and returns that one, or adds it and returns {@code null}.
     */
    public Ticket<?> put(final Ticket<?> ticket) {
        final Ticket<?> replaced = this.table.put(key(ticket), ticket);
        if (replaced == null) {
            final int level = ticket.getTicketLevel() - LOWEST_LEVEL;
            if (this.countByLevel[level]++ == 0) {
                this.heldLevels |= 1 << level;
            }
        }
        return replaced;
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
        }
        return removed;
    }

    public int size() {
        return this.table.size();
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
