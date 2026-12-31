package io.canvasmc.canvas.util;

import it.unimi.dsi.fastutil.objects.Object2BooleanOpenHashMap;
import net.minecraft.world.level.pathfinder.BinaryHeap;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.phys.AABB;

/**
 * What one path search works in. A search starts and ends in one call, so the thread it runs on lends
 * this to it and takes it back, and a mob keeps nothing of its last search but the path.
 */
public final class PathScratch {

    // a search that went past this gives the larger tables back, so clearing them stays cheap
    private static final int KEPT_ENTRIES = 1024;
    private static final ThreadLocal<PathScratch> IDLE = new ThreadLocal<>();

    public final PathPlaces places = new PathPlaces();
    public final Object2BooleanOpenHashMap<AABB> collisions = new Object2BooleanOpenHashMap<>();
    public final float[] maluses = new float[PathType.values().length]; // NaN until asked
    public final Node[] neighbors = new Node[32];
    public final BinaryHeap openSet = new BinaryHeap();

    private PathScratch() {
        java.util.Arrays.fill(this.maluses, Float.NaN);
    }

    public static PathScratch take() {
        final PathScratch idle = IDLE.get();
        if (idle == null) {
            return new PathScratch();
        }

        IDLE.set(null);
        return idle;
    }

    public void giveBack() {
        this.clear();
        IDLE.set(this);
    }

    public void clear() {
        this.places.clear();
        this.collisions.clear();
        this.collisions.trim(KEPT_ENTRIES);
        java.util.Arrays.fill(this.maluses, Float.NaN);
        java.util.Arrays.fill(this.neighbors, null);
        this.openSet.clear();
    }
}
