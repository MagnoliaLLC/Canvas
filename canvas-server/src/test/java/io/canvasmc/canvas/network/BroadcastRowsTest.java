package io.canvasmc.canvas.network;

import io.canvasmc.canvas.world.entities.ViewerSlots;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Checks which entries of a log a slot is found to receive against the audience each was sent to, in blocks that are full
 * and in the one still being written.
 */
@Normal
public class BroadcastRowsTest {
    private static final int WORDS = 3;

    @RepeatedTest(20)
    public void findsWhatTheSlotWasSent(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        final BroadcastLog.Pages pages = new BroadcastLog.Pages(new BroadcastLog(new ViewerSlots()), Thread.currentThread(), WORDS, -1);
        final List<long[]> audiences = new ArrayList<>();
        for (int written = 0; written < 5; ++written) {
            for (int left = random.nextInt(1, 2 * BroadcastLog.BLOCK); left > 0; --left) {
                final long[] audience = random.longs(WORDS).toArray();
                audiences.add(audience.clone());
                pages.add(new ClientboundSetHeldSlotPacket(0), audience, Unpooled.buffer());
            }
            for (int lookup = 0; lookup < 500; ++lookup) {
                final int slot = random.nextInt(WORDS << 6);
                final int from = random.nextInt(audiences.size());
                final int end = Math.min(audiences.size(), (from / BroadcastLog.BLOCK + 1) * BroadcastLog.BLOCK);
                final int to = random.nextInt(from + 1, end + 1);
                long sent = 0L;
                for (int entry = from; entry < to; ++entry) {
                    sent |= (audiences.get(entry)[slot >>> 6] >>> slot & 1L) << entry;
                }
                assertEquals(sent, pages.received(slot, from, to), "slot " + slot + ", entries " + from + " to " + to);
            }
        }
    }
}
