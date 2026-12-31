package io.canvasmc.canvas.world.chunk;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.minecraft.server.level.Ticket;
import net.minecraft.server.level.TicketType;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Checks that every timed ticket leaves its chunk on the tick a countdown of one per tick removes it, and reads the
 * ticks that countdown has left until then, whatever is added, renewed and removed in between.
 */
@Normal
public class SectionTicketExpiryTest {

    private static final int CHUNKS = 12;
    private static final TicketType[] TYPES = {TicketType.UNKNOWN, TicketType.DELAYED, TicketType.PORTAL, TicketType.PLAYER_SPAWN};

    @RepeatedTest(8)
    public void leavesOnTheTickOfTheCountdown(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        final SectionTicketExpiry expiry = new SectionTicketExpiry();
        final Map<Long, List<Counted>> held = new HashMap<>();

        for (int tick = 0; tick < 4_000; ++tick) {
            for (int change = random.nextInt(4); change > 0; --change) {
                this.change(random, expiry, held);
            }
            final List<Ticket> expected = countDown(held);
            assertEquals(expected, sweep(expiry, held), "removed on tick " + tick);
            for (final List<Counted> tickets : held.values()) {
                for (final Counted counted : tickets) {
                    assertEquals(counted.left, expiry.ticksLeft(counted.ticket), "left on tick " + tick);
                }
            }
        }
    }

    private void change(final Random random, final SectionTicketExpiry expiry, final Map<Long, List<Counted>> held) {
        final long chunkKey = random.nextInt(CHUNKS);
        final List<Counted> tickets = held.get(chunkKey);
        if (tickets == null || random.nextInt(3) != 0) {
            final Counted added = new Counted(new Ticket(TYPES[random.nextInt(TYPES.length)], 33), 1L + random.nextInt(random.nextBoolean() ? 3 : 60));
            held.computeIfAbsent(chunkKey, _ -> new ArrayList<>()).add(added);
            expiry.stamp(added.ticket, chunkKey, added.left);
        } else if (random.nextBoolean()) {
            final Counted renewed = tickets.get(random.nextInt(tickets.size()));
            renewed.left = 1L + random.nextInt(60);
            expiry.stamp(renewed.ticket, chunkKey, renewed.left);
        } else {
            tickets.remove(random.nextInt(tickets.size()));
            if (tickets.isEmpty()) {
                held.remove(chunkKey);
                expiry.forget(chunkKey);
            }
        }
    }

    private static List<Ticket> countDown(final Map<Long, List<Counted>> held) {
        final List<Ticket> removed = new ArrayList<>();
        for (final List<Counted> tickets : held.values()) {
            for (final Counted counted : tickets) {
                if (--counted.left <= 0L) {
                    removed.add(counted.ticket);
                }
            }
        }
        return removed;
    }

    private static List<Ticket> sweep(final SectionTicketExpiry expiry, final Map<Long, List<Counted>> held) {
        final List<Ticket> removed = new ArrayList<>();
        if (!expiry.dueThisTick()) {
            expiry.countIdleTick();
            return removed;
        }
        final long elapsed = expiry.beginSweep();
        for (final Iterator<Map.Entry<Long, List<Counted>>> chunks = held.entrySet().iterator(); chunks.hasNext(); ) {
            final Map.Entry<Long, List<Counted>> chunk = chunks.next();
            if (!expiry.beginChunk(chunk.getKey())) {
                continue;
            }
            chunk.getValue().removeIf(counted -> {
                if (counted.ticket.moonrise$getRemoveDelay() <= elapsed) {
                    removed.add(counted.ticket);
                    return true;
                }
                expiry.keep(counted.ticket, counted.ticket.moonrise$getRemoveDelay());
                return false;
            });
            expiry.endChunk(chunk.getKey());
            if (chunk.getValue().isEmpty()) {
                chunks.remove();
                expiry.forget(chunk.getKey());
            }
        }
        expiry.endSweep();
        return removed;
    }

    private static final class Counted {
        private final Ticket ticket;
        private long left;

        private Counted(final Ticket ticket, final long left) {
            this.ticket = ticket;
            this.left = left;
        }
    }
}
