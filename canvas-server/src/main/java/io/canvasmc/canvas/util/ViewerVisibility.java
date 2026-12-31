package io.canvasmc.canvas.util;

import it.unimi.dsi.fastutil.booleans.BooleanConsumer;
import it.unimi.dsi.fastutil.booleans.BooleanPredicate;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * What one viewer sees of the targets that don't follow their own default: the visibility the viewer is held at and
 * the plugins holding it there. A hide, a show or a default reset for a target, and the player info it sends, run under
 * that target's entry, as do the join, quit, profile and listing info sent to the viewer about it, so the changes for
 * one pair made from different regions apply in one order and reach the viewer's connection in that order. The batch a
 * joining viewer is sent is built outside any entry, so the viewer rechecks each target in it under its entry.
 *
 * @implNote Callbacks run inside {@link ConcurrentHashMap#compute}, so they must not block or touch this viewer's
 *     entries.
 */
public final class ViewerVisibility {
    private static final Set<UUID> HELD = ConcurrentHashMap.newKeySet();
    private static final Map<UUID, Integer> HIDDEN = new ConcurrentHashMap<>(); // how many viewers a target is held hidden from
    private final Map<UUID, Forced> entries = new ConcurrentHashMap<>();
    private volatile boolean left;

    /**
     * Forgets the target as it leaves the world
     *
     * @param target
     *     the target's id
     *
     * @return {@code true} if a viewer may still hold the target, so every viewer's entry for it has to be dropped,
     *     {@code false} if no viewer holds it
     */
    public static boolean release(final UUID target) {
        return HELD.remove(target);
    }

    /**
     * Gets if some viewer in the game may be held from seeing the target
     *
     * @param target
     *     the target's id
     *
     * @return {@code false} if every viewer sees the target or follows its default, {@code true} otherwise
     */
    public static boolean isHidden(final UUID target) {
        return !HIDDEN.isEmpty() && HIDDEN.containsKey(target);
    }

    /**
     * Leaves the game, what the viewer is held at stays but doesn't make a target {@link #isHidden hidden} anymore
     */
    public void leave() {
        this.left = true;
        for (final UUID target : this.entries.keySet()) {
            this.uncount(target);
        }
    }

    private void uncount(final UUID target) {
        this.entries.computeIfPresent(target, (uuid, forced) -> {
            if (!forced.counted()) {
                return forced;
            }

            count(uuid, -1);
            return new Forced(forced.visible(), forced.plugins(), false);
        });
    }

    private static void count(final UUID target, final int change) {
        HIDDEN.compute(target, (_, viewers) -> {
            final int now = (viewers == null ? 0 : viewers) + change;
            return now <= 0 ? null : now;
        });
    }

    // a target is hidden from before the viewer is held until after it no longer is
    private void update(final UUID target, final BiFunction<UUID, @Nullable Forced, @Nullable Forced> change) {
        this.entries.compute(target, (uuid, forced) -> {
            final Forced changed = change.apply(uuid, forced);
            if (changed == forced) {
                return forced;
            }

            if (forced != null && forced.counted()) {
                count(uuid, -1);
            }
            if (changed == null || changed.visible() || this.left) {
                return changed;
            }

            count(uuid, 1);
            return new Forced(false, changed.plugins(), true);
        });

        if (this.left) {
            // it may have left after that was read, and only have uncounted the entries there were
            this.uncount(target);
        }
    }

    /**
     * Gets if no target is held away from its default
     *
     * @return {@code true} if every target follows its default, {@code false} otherwise
     */
    public boolean isEmpty() {
        return this.entries.isEmpty();
    }

    /**
     * Gets if the viewer currently sees the target
     *
     * @param target
     *     the target's id
     * @param visibleByDefault
     *     the target's default
     *
     * @return {@code true} if the target is visible to the viewer, {@code false} otherwise
     */
    public boolean canSee(final UUID target, final boolean visibleByDefault) {
        if (visibleByDefault && !isHidden(target)) {
            return true;
        }

        final Forced forced = this.entries.get(target);
        return forced == null ? visibleByDefault : forced.visible();
    }

    /**
     * Records that a plugin wants the target visible or hidden. The default is read under the entry, and a held
     * visibility that matches it is left over from before a default change whose reset hasn't reached this viewer
     * yet, so it counts as no entry.
     *
     * @param target
     *     the target's id
     * @param visible
     *     whether the plugin wants the target visible
     * @param visibleByDefault
     *     reads the target's default
     * @param plugin
     *     gets the plugin's reference, {@code null} for none
     * @param sender
     *     sends the target's player info when what the viewer sees changes
     * @param held
     *     whether the target's removal drops it from every viewer, so a new entry is recorded for {@link #release};
     *     such a target's changes run on its region, as its removal does
     *
     * @return {@code true} if what the viewer sees changed, {@code false} otherwise
     */
    public boolean change(final UUID target, final boolean visible, final BooleanSupplier visibleByDefault, final Supplier<? extends @Nullable Object> plugin, final BooleanConsumer sender, final boolean held) {
        final boolean[] changed = new boolean[1];

        this.update(target, (uuid, forced) -> {
            final boolean byDefault = visibleByDefault.getAsBoolean();
            if (forced == null || forced.visible() == byDefault) {
                if (visible == byDefault) {
                    return forced;
                }

                final ObjectOpenHashSet<@Nullable Object> plugins = new ObjectOpenHashSet<>();
                plugins.add(plugin.get());
                changed[0] = true;
                sender.accept(visible);
                if (held) {
                    HELD.add(target);
                }
                return new Forced(visible, plugins, false);
            }

            if (forced.visible() == visible) {
                forced.plugins().add(plugin.get());
                return forced;
            }

            forced.plugins().remove(plugin.get());
            if (!forced.plugins().isEmpty()) {
                return forced;
            }

            changed[0] = true;
            sender.accept(visible);
            return null;
        });

        return changed[0];
    }

    /**
     * Drops the target's entry after its default changed
     *
     * @param target
     *     the target's id
     * @param visible
     *     the target's new default
     * @param sender
     *     sends the target's player info when what the viewer sees changes
     *
     * @return {@code true} if what the viewer sees changed, {@code false} otherwise
     */
    public boolean reset(final UUID target, final boolean visible, final BooleanConsumer sender) {
        final boolean[] changed = new boolean[1];

        this.update(target, (uuid, forced) -> {
            if ((forced == null ? !visible : forced.visible()) != visible) {
                changed[0] = true;
                sender.accept(visible);
            }

            return null;
        });

        return changed[0];
    }

    /**
     * Runs the action under the target's entry with what the viewer sees of it
     *
     * @param target
     *     the target's id
     * @param visibleByDefault
     *     reads the target's default
     * @param keep
     *     the action, returning {@code false} to drop the entry
     *
     * @return {@code true} if the target was visible to the viewer, {@code false} otherwise
     */
    public boolean apply(final UUID target, final BooleanSupplier visibleByDefault, final BooleanPredicate keep) {
        final boolean[] visible = new boolean[1];

        this.update(target, (uuid, forced) -> {
            visible[0] = forced == null ? visibleByDefault.getAsBoolean() : forced.visible();
            return keep.test(visible[0]) ? forced : null;
        });

        return visible[0];
    }

    /**
     * Runs the action under the target's entry, leaving the entry as it was
     *
     * @param target
     *     the target's id
     * @param action
     *     the action
     */
    public void run(final UUID target, final Runnable action) {
        this.entries.compute(target, (uuid, forced) -> {
            action.run();
            return forced;
        });
    }

    /**
     * Drops the target's entry, sending nothing
     *
     * @param target
     *     the target's id
     */
    public void remove(final UUID target) {
        this.update(target, (uuid, forced) -> null);
    }

    private record Forced(boolean visible, ObjectOpenHashSet<@Nullable Object> plugins, boolean counted) {
    }
}
