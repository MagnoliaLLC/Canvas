package io.canvasmc.canvas.world.events;

import java.util.Arrays;
import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.gameevent.GameEventListener;
import org.jspecify.annotations.Nullable;

/**
 * Which events anyone in a section listens to. Listeners there share very few answers, so an event nobody waits for is
 * turned away once instead of by each of them.
 */
public final class ListenedEvents {
    // tags and sets of events, each only once
    private @Nullable Object[] interests = new Object[1];
    private int[] counts = new int[1];
    private int size;
    private int unknown;

    /**
     * Counts a listener
     *
     * @param listener
     *     the listener
     */
    public void add(final GameEventListener listener) {
        final Object interest = listener.canvas$interest();
        if (interest == null) {
            ++this.unknown;
            return;
        }

        int index = this.indexOf(interest);
        if (index == -1) {
            index = this.size++;
            if (index == this.interests.length) {
                this.interests = Arrays.copyOf(this.interests, index << 1);
                this.counts = Arrays.copyOf(this.counts, index << 1);
            }
            this.interests[index] = interest;
            this.counts[index] = 0;
        }
        ++this.counts[index];
    }

    /**
     * Stops counting a listener
     *
     * @param listener
     *     the listener, which was counted before
     */
    public void remove(final GameEventListener listener) {
        final Object interest = listener.canvas$interest();
        if (interest == null) {
            --this.unknown;
            return;
        }

        final int index = this.indexOf(interest);
        if (index != -1 && --this.counts[index] == 0) {
            final int last = --this.size;
            this.interests[index] = this.interests[last];
            this.counts[index] = this.counts[last];
            this.interests[last] = null;
        }
    }

    /**
     * Counts all listeners anew
     *
     * @param listeners
     *     the listeners
     */
    public void recount(final List<GameEventListener> listeners) {
        Arrays.fill(this.interests, null);
        this.size = 0;
        this.unknown = 0;
        for (final GameEventListener listener : listeners) {
            this.add(listener);
        }
    }

    private int indexOf(final Object interest) {
        for (int i = 0; i < this.size; ++i) {
            if (this.interests[i] == interest) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Gets if somebody may do something about an event
     *
     * @param event
     *     the event
     *
     * @return {@code true} if somebody may, {@code false} if everyone ignores it
     */
    @SuppressWarnings("unchecked")
    public boolean contain(final Holder<GameEvent> event) {
        if (this.unknown != 0) {
            return true;
        }
        for (int i = 0; i < this.size; ++i) {
            final Object interest = this.interests[i];
            if (interest instanceof final TagKey<?> tag ? event.is((TagKey<GameEvent>) tag) : ((HolderSet<GameEvent>) interest).contains(event)) {
                return true;
            }
        }
        return false;
    }
}
