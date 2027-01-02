package io.canvasmc.canvas.world.inventory;

import net.minecraft.world.entity.Entity;
import org.jspecify.annotations.Nullable;

/**
 * Counts the changes of the stacks something holds. It leads nowhere, so a plugin that keeps a stack doesn't keep
 * whoever held it.
 */
public final class StackChanges implements StackHolder {

    private int version;
    private @Nullable Entity resting; // isn't ticked, so it has to be told

    @Override
    public void canvas$stackChanged() {
        ++this.version;
        final Entity entity = this.resting;
        if (entity != null) {
            entity.canvas$stirSafely();
        }
    }

    /**
     * Sets the entity that has to be ticked again once a stack changes
     *
     * @param entity
     *     the entity, {@code null} while it is ticked
     */
    public void watch(final @Nullable Entity entity) {
        this.resting = entity;
    }

    public int version() {
        return this.version;
    }
}
