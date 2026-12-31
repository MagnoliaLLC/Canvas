package io.canvasmc.canvas.world.waypoints;

import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Checks that a change written late does not take the place of the one that came after it.
 */
@Normal
public class WaypointSlotsTest {

    private static long change(final int number, final int slot) {
        return (long) number << 32 | (long) slot << 1;
    }

    @Test
    public void keepsTheLaterChange() {
        assertEquals(change(1024, 7), WaypointSlots.later(0L, change(1024, 7)));
        assertEquals(change(2048, 3), WaypointSlots.later(change(1024, 7), change(2048, 3)));
        assertEquals(change(2048, 3), WaypointSlots.later(change(2048, 3), change(1024, 7)));
        assertEquals(change(Integer.MIN_VALUE, 3), WaypointSlots.later(change(Integer.MAX_VALUE, 7), change(Integer.MIN_VALUE, 3)));
        assertEquals(change(Integer.MIN_VALUE, 3), WaypointSlots.later(change(Integer.MIN_VALUE, 3), change(Integer.MAX_VALUE, 7)));
    }
}
