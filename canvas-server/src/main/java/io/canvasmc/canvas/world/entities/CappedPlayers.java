package io.canvasmc.canvas.world.entities;

/**
 * The players with as many mobs of a category around them as they may have, a bit per slot, so that a chunk knows if one
 * is near without counting for each.
 */
public final class CappedPlayers {
    private static final int WORD_SHIFT = 6;

    private final ViewerSlots slots;
    private final int joins;
    private final int[] limits;
    private final long[][] capped;

    /**
     * Starts with nobody at the limit
     *
     * @param slots
     *     the players of the region
     * @param limits
     *     how many mobs of each category a player may have
     */
    public CappedPlayers(final ViewerSlots slots, final int[] limits) {
        this.slots = slots;
        this.joins = slots.joins();
        this.limits = limits;
        this.capped = new long[limits.length][slots.words()];
    }

    /**
     * Gets if this still knows everyone, which it doesn't once a player joined
     *
     * @return {@code true} if it does, {@code false} otherwise
     */
    public boolean isCurrent() {
        return this.slots.joins() == this.joins;
    }

    /**
     * Records how many mobs of a category the slot's player has now, which only grows
     *
     * @param category
     *     the category
     * @param slot
     *     the slot
     * @param mobs
     *     how many
     */
    public void count(final int category, final int slot, final int mobs) {
        if (category < this.limits.length && mobs >= this.limits[category]) {
            this.capped[category][slot >>> WORD_SHIFT] |= 1L << slot;
        }
    }

    /**
     * Gets if mobs of a category may spawn for those near
     *
     * @param near
     *     who is near
     * @param distance
     *     the distance
     * @param category
     *     the category
     *
     * @return {@code true} if there is somebody and nobody has as many as it may, {@code false} otherwise
     */
    public boolean mayGetMobs(final NearbySlots near, final int distance, final int category) {
        return near.size(distance) != 0 && !near.anyOf(distance, this.capped[category]);
    }
}
