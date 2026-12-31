package io.canvasmc.canvas.util;

import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that a target is only hidden for as long as somebody in the game is held from seeing it.
 */
@Normal
public class ViewerVisibilityTest {

    private static void hide(final ViewerVisibility viewer, final UUID target, final Object plugin) {
        viewer.change(target, false, () -> true, () -> plugin, visible -> {}, false);
    }

    @Test
    public void countsEveryViewerOnce() {
        final UUID target = UUID.randomUUID();
        final ViewerVisibility one = new ViewerVisibility();
        final ViewerVisibility other = new ViewerVisibility();
        hide(one, target, "first");
        hide(one, target, "second");
        hide(other, target, "first");
        assertTrue(ViewerVisibility.isHidden(target));

        one.change(target, true, () -> true, () -> "first", visible -> {}, false);
        one.change(target, true, () -> true, () -> "second", visible -> {}, false);
        assertTrue(ViewerVisibility.isHidden(target));
        assertTrue(one.canSee(target, true));
        assertFalse(other.canSee(target, true));

        other.leave();
        assertFalse(ViewerVisibility.isHidden(target));
        other.remove(target);
        hide(other, target, "first");
        assertFalse(ViewerVisibility.isHidden(target));
        one.leave();
    }

    @Test
    public void isNotHiddenByAViewerThatLeftMeanwhile() throws Exception {
        final CyclicBarrier start = new CyclicBarrier(2);
        for (int round = 0; round < 20_000; ++round) {
            final UUID target = UUID.randomUUID();
            final ViewerVisibility viewer = new ViewerVisibility();
            if ((round & 1) == 0) {
                hide(viewer, target, "first");
            }
            final boolean shows = (round & 2) == 0;
            final Thread other = Thread.ofVirtual().start(() -> {
                try {
                    start.await();
                } catch (final Exception exception) {
                    throw new IllegalStateException(exception);
                }
                viewer.change(target, shows, () -> true, () -> "first", visible -> {}, false);
            });
            start.await();
            viewer.leave();
            other.join();
            assertFalse(ViewerVisibility.isHidden(target));
        }
    }
}
