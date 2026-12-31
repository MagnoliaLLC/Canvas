package io.canvasmc.canvas.world.chunk;

import ca.spottedleaf.moonrise.patches.chunk_system.player.RegionizedPlayerChunkLoader;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkHolderManager;
import ca.spottedleaf.moonrise.patches.chunk_system.util.stream.TicketSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.TreeMap;
import net.minecraft.server.level.Ticket;
import net.minecraft.server.level.TicketType;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Checks that the tickets of a chunk answer everything as one set in order, whichever of them are kept by player.
 */
@Normal
public class PlayerTicketsTest {

    private static final TicketType[] TYPES = {
        RegionizedPlayerChunkLoader.PLAYER_TICKET, RegionizedPlayerChunkLoader.PLAYER_TICKET,
        RegionizedPlayerChunkLoader.PLAYER_TICKET_DELAYED, TicketType.UNKNOWN, TicketType.FORCED
    };

    @RepeatedTest(20)
    @SuppressWarnings({"unchecked", "rawtypes"})
    public void isOneSetInOrder(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        final int players = 1 + random.nextInt(60);
        final TicketSet set = new TicketSet(4);
        final TreeMap<Ticket, Ticket> expected = new TreeMap<>();

        for (int change = 0; change < 5_000; ++change) {
            final Ticket ticket = randomTicket(random, players);
            switch (random.nextInt(6)) {
                case 0, 1 -> {
                    final Ticket replaced = expected.remove(ticket);
                    expected.put(ticket, ticket);
                    assertSame(Objects.requireNonNullElse(replaced, ticket), set.replace(ticket));
                }
                case 2 -> assertEquals(expected.putIfAbsent(ticket, ticket) == null, set.add(ticket));
                case 3 -> assertEquals(expected.remove(ticket) != null, set.remove(ticket));
                case 4 -> assertSame(expected.remove(ticket), set.removeAndGet(ticket));
                default -> {
                    if (random.nextInt(20) == 0) {
                        final Iterator<Ticket> tickets = set.iterator();
                        for (final Iterator<Ticket> others = expected.values().iterator(); others.hasNext(); ) {
                            assertSame(others.next(), tickets.next());
                            if (random.nextInt(4) == 0) {
                                others.remove();
                                tickets.remove();
                            }
                        }
                    }
                }
            }
            check(set, expected);
        }
    }

    @RepeatedTest(5)
    @SuppressWarnings({"unchecked", "rawtypes"})
    public void onlyDueTicketsExpire(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        final SectionTicketExpiry expiry = new SectionTicketExpiry();
        final TicketSet set = new TicketSet(4);
        final TreeMap<Ticket, Ticket> expected = new TreeMap<>();
        for (int tick = 0; tick < 2_000; ++tick) {
            for (int added = random.nextInt(4); added > 0; --added) {
                final Ticket ticket = randomTicket(random, 40);
                if (expected.putIfAbsent(ticket, ticket) == null) {
                    set.add(ticket);
                    if (ticket.moonrise$getRemoveDelay() > 0L) {
                        expiry.stamp(ticket, 0L, 1L + random.nextInt(20));
                    }
                }
            }
            final long elapsed = expiry.beginSweep();
            final List<Ticket> due = new ArrayList<>(expected.values());
            due.removeIf(ticket -> ticket.moonrise$getRemoveDelay() == Long.MIN_VALUE || ticket.moonrise$getRemoveDelay() > elapsed);
            expected.values().removeAll(due);
            final Ticket[] removed = new Ticket[set.size()];
            final int count = set.expireAndRemoveInto(removed, elapsed, expiry);
            assertEquals(due, Arrays.asList(removed).subList(0, count));
            check(set, expected);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Ticket randomTicket(final Random random, final int players) {
        final TicketType type = TYPES[random.nextInt(TYPES.length)];
        final int level = ChunkHolderManager.ENTITY_TICKING_TICKET_LEVEL - 1 + random.nextInt(ChunkHolderManager.MAX_TICKET_LEVEL - ChunkHolderManager.ENTITY_TICKING_TICKET_LEVEL + 2);
        final Ticket ticket = new Ticket(type, level, type.timeout() <= 0L ? Long.MIN_VALUE : type.timeout());
        ticket.moonrise$setIdentifier(type.moonrise$getIdentifierComparator() == null ? null : (Long) (long) random.nextInt(players));
        return ticket;
    }

    @SuppressWarnings("rawtypes")
    private static void check(final TicketSet set, final TreeMap<Ticket, Ticket> expected) {
        final List<Ticket> tickets = new ArrayList<>(expected.values());
        assertEquals(tickets.size(), set.size());
        assertEquals(tickets.isEmpty(), set.isEmpty());
        assertSameTickets(tickets, new ArrayList<>(set));
        assertSameTickets(tickets, new ArrayList<>(set.copy()));
        assertSameTickets(tickets, Arrays.stream(set.copyBackingArray()).filter(Objects::nonNull).toList());
        if (!tickets.isEmpty()) {
            assertSame(tickets.getFirst(), set.first());
            assertSame(tickets.getLast(), set.last());
            assertEquals(tickets.getFirst().getTicketLevel(), set.canvas$getLowestLevel());
        }
    }

    @SuppressWarnings("rawtypes")
    private static void assertSameTickets(final List<Ticket> expected, final List<Ticket> actual) {
        assertEquals(expected.size(), actual.size());
        for (int i = 0; i < expected.size(); ++i) {
            assertSame(expected.get(i), actual.get(i));
        }
    }
}
