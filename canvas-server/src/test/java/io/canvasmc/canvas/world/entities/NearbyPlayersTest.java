package io.canvasmc.canvas.world.entities;

import ca.spottedleaf.moonrise.common.misc.NearbyPlayers;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Checks that a helper thread which is late never writes where the next tick reads.
 */
@Normal
public class NearbyPlayersTest {

    @Test
    public void neverSharesWhatALateHelperWritesTo() {
        final NearbyPlayers players = new NearbyPlayers(null, null);
        final ViewerChanges[] first = players.canvas$viewerChanges(3);
        final ViewerChanges kept = first[0];
        final ViewerChanges late = first[1];
        first[1] = null; // taken from the helper, as the tick does not wait for it

        final ViewerChanges[] second = players.canvas$viewerChanges(3);
        assertNotSame(first, second);
        assertSame(kept, second[0]);
        assertNotNull(second[1]);
        assertNotSame(late, second[1]);

        final ViewerChanges[] fewer = players.canvas$viewerChanges(2);
        assertEquals(2, fewer.length);
        assertSame(second[1], fewer[1]);
    }
}
