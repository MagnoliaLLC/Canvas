package io.canvasmc.canvas.world.chunk;

import ca.spottedleaf.moonrise.patches.starlight.light.SWMRNibbleArray;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import net.minecraft.world.level.chunk.DataLayer;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;

/**
 * Checks that light is sent for the sections it was sent for before.
 */
@Normal
public class LightSectionsTest {

    @Test
    public void sendsTheSectionsVanillaSends() {
        final SWMRNibbleArray nullNibble = new SWMRNibbleArray(null, false);
        final SWMRNibbleArray hiddenNibble = new SWMRNibbleArray(new byte[SWMRNibbleArray.ARRAY_SIZE], true);
        final SWMRNibbleArray uninitNibble = new SWMRNibbleArray();
        final byte[] data = new byte[SWMRNibbleArray.ARRAY_SIZE];
        data[0] = 0x5A;
        data[2047] = 0x3C;
        final SWMRNibbleArray initNibble = new SWMRNibbleArray(data.clone(), false);

        final SWMRNibbleArray[] nibbles = {nullNibble, hiddenNibble, uninitNibble, initNibble};
        final BitSet expectedMask = new BitSet();
        final BitSet expectedEmpty = new BitSet();
        final List<byte[]> expectedUpdates = new ArrayList<>();
        final BitSet actualMask = new BitSet();
        final BitSet actualEmpty = new BitSet();
        final List<byte[]> actualUpdates = new ArrayList<>();

        for (int i = 0; i < nibbles.length; ++i) {
            final DataLayer vanilla = nibbles[i].toVanillaNibble();
            if (vanilla != null) {
                if (vanilla.isEmpty()) {
                    expectedEmpty.set(i);
                } else {
                    expectedMask.set(i);
                    expectedUpdates.add(vanilla.getData());
                }
            }
            nibbles[i].canvas$fillLightUpdate(i, actualMask, actualEmpty, actualUpdates);
        }

        assertEquals(expectedMask, actualMask);
        assertEquals(expectedEmpty, actualEmpty);
        assertEquals(expectedUpdates.size(), actualUpdates.size());
        assertArrayEquals(expectedUpdates.getFirst(), actualUpdates.getFirst());

        // what is sent is a copy
        actualUpdates.getFirst()[0] = 0;
        assertEquals(0x5A, initNibble.toVanillaNibble().getData()[0]);
        assertFalse(expectedMask.isEmpty());
        assertNotSame(expectedUpdates.getFirst(), actualUpdates.getFirst());
    }
}
