package io.canvasmc.canvas.util;

import it.unimi.dsi.fastutil.objects.Object2BooleanOpenHashMap;
import net.minecraft.world.level.pathfinder.BinaryHeap;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.NodeEvaluator;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;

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
    private @Nullable NodeEvaluator keptFor;

    private PathScratch() {
        java.util.Arrays.fill(this.maluses, Float.NaN);
    }

    /**
     * Lets each search of an evaluator use the types and floors the ones before it found, until {@link #forget()}. Nothing
     * those depend on may change in between: no block, no entity, nothing of the mob.
     *
     * @param evaluator
     *     the evaluator that is about to search again and again
     */
    public static void keepFor(final NodeEvaluator evaluator) {
        PathScratch idle = IDLE.get();
        if (idle == null) {
            idle = new PathScratch();
            IDLE.set(idle);
        }
        idle.keptFor = evaluator;
    }

    public static void forget() {
        final PathScratch idle = IDLE.get();
        if (idle != null) {
            idle.clear();
        }
    }

    public static PathScratch take(final NodeEvaluator evaluator) {
        final PathScratch idle = IDLE.get();
        if (idle == null) {
            return new PathScratch();
        }

        IDLE.set(null);
        if (idle.keptFor != null && idle.keptFor != evaluator) {
            idle.clear();
        }
        return idle;
    }

    public void giveBack() {
        if (this.keptFor == null) {
            this.clear();
        } else {
            this.places.forgetNodes();
            this.clearSearch();
        }
        IDLE.set(this);
    }

    public void clear() {
        this.keptFor = null;
        this.places.clear();
        this.collisions.clear();
        this.collisions.trim(KEPT_ENTRIES);
        this.clearSearch();
    }

    private void clearSearch() {
        java.util.Arrays.fill(this.maluses, Float.NaN);
        java.util.Arrays.fill(this.neighbors, null);
        this.openSet.clear();
    }
}
