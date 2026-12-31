package io.canvasmc.canvas.world.chunk;

import ca.spottedleaf.moonrise.common.list.ShortList;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Checks the list of the blocks that tick in a section against a set, both when it is short enough to be looked through
 * and when it isn't.
 */
@Normal
public class TickingBlocksTest {

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 200, 511, 512, 513, 4000, 4096})
    public void holdsWhatASetDoes(final int first) {
        final Random random = new Random(first);
        final ShortList list = new ShortList();
        final Set<Short> expected = new HashSet<>();
        final short[] values = new short[4096];
        for (int index = 0; index < first; ++index) {
            values[index] = (short) index;
            expected.add((short) index);
        }
        list.canvas$addNew(values, first / 2);
        System.arraycopy(values, first / 2, values, 0, first - first / 2);
        list.canvas$addNew(values, first - first / 2);
        assertHolds(expected, list);

        for (int step = 0; step < 40_000; ++step) {
            final short value = (short) random.nextInt(4096);
            // grows past what is looked through, and shrinks again
            if (random.nextInt(100) < (step / 10_000 % 2 == 0 ? 70 : 30)) {
                assertEquals(expected.add(value), list.add(value));
            } else {
                assertEquals(expected.remove(value), list.remove(value));
            }
            assertEquals(expected.size(), list.size());
            if (step % 1_000 == 0) {
                assertHolds(expected, list);
            }
        }
        assertHolds(expected, list);

        list.clear();
        expected.clear();
        assertHolds(expected, list);
        assertEquals(true, list.add((short) 5));
        assertEquals(false, list.add((short) 5));
    }

    private static void assertHolds(final Set<Short> expected, final ShortList list) {
        final Set<Short> held = new HashSet<>();
        for (int index = 0; index < list.size(); ++index) {
            held.add(list.getRaw(index));
        }
        assertEquals(expected.size(), list.size());
        assertEquals(expected, held);
    }
}
