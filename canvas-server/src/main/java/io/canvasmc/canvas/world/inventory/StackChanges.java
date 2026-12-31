package io.canvasmc.canvas.world.inventory;

/**
 * Counts the changes of the stacks something holds. It leads nowhere, so a plugin that keeps a stack doesn't keep
 * whoever held it.
 */
public final class StackChanges implements StackHolder {

    private int version;

    @Override
    public void canvas$stackChanged() {
        ++this.version;
    }

    public int version() {
        return this.version;
    }
}
