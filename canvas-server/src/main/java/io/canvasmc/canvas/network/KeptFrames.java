package io.canvasmc.canvas.network;

import java.util.Locale;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * What is sent to many players, with the bytes it was written as.
 */
@NullMarked
abstract class KeptFrames {
    private volatile @Nullable Frame frames;

    final byte @Nullable [] frame(final int threshold, final @Nullable Locale locale) {
        for (Frame frame = this.frames; frame != null; frame = frame.next) {
            if (frame.threshold == threshold && Objects.equals(frame.locale, locale)) {
                return frame.bytes;
            }
        }
        return null;
    }

    // several event loops may keep the same one, or lose another's, for it to be written anew
    final void keep(final int threshold, final @Nullable Locale locale, final byte[] bytes) {
        this.frames = new Frame(threshold, locale, bytes, this.frames);
    }

    private record Frame(int threshold, @Nullable Locale locale, byte[] bytes, @Nullable Frame next) {
    }
}
