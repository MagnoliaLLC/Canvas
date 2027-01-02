package io.canvasmc.canvas.world.entities;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import org.jspecify.annotations.Nullable;

/**
 * Every mob of a region that may follow a path, and some that no longer do. A changed block only asks those
 * whose way leads past it: once enough blocks change, each mob is placed in the chunks that can matter to it
 * and is found there until it moves or gets another path.
 */
public final class PathFollowers {

    private static final int FEW = 16;
    private static final int LOOKS_BEFORE_PLACING = 16;
    private static final int MOST_CHUNKS = 64;
    private static final int NONE = -1;

    // the loose ones come first and are asked each time, the placed ones follow
    private @Nullable Mob[] mobs = new Mob[FEW];
    private int size;
    private int loose;
    private int neverPlaced;
    private long asked;

    private final Long2IntOpenHashMap firstOfChunk = new Long2IntOpenHashMap();
    private @Nullable Mob[] entries = new Mob[FEW];
    private int[] nextOfChunk = new int[FEW];
    private int entryCount;

    public PathFollowers() {
        this.firstOfChunk.defaultReturnValue(NONE);
    }

    public void add(final Mob mob) {
        if (mob.canvas$followers == this) {
            this.loosen(mob);
            return;
        }

        mob.canvas$followers = this;
        mob.canvas$pathPlaced = false;
        if (this.size == this.mobs.length) {
            this.mobs = Arrays.copyOf(this.mobs, this.size << 1);
        }
        if (this.loose != this.size) {
            this.put(this.size, this.mobs[this.loose]);
        }
        this.put(this.loose++, mob);
        ++this.size;
    }

    public void remove(final Mob mob) {
        if (mob.canvas$followers != this) {
            return;
        }

        this.loosen(mob);
        final int lastLoose = --this.loose;
        final int last = --this.size;
        final Mob moved = this.mobs[lastLoose];
        if (last != lastLoose) {
            this.put(lastLoose, this.mobs[last]);
        }
        this.mobs[last] = null;
        if (moved != mob) {
            this.put(mob.canvas$followerSpot, moved);
        }
        this.neverPlaced = Math.min(this.neverPlaced, this.loose);
        mob.canvas$followers = null;
    }

    public boolean contains(final Mob mob) {
        return mob.canvas$followers == this;
    }

    public void addAllTo(final PathFollowers into) {
        for (int i = 0; i < this.size; ++i) {
            into.add(this.mobs[i]);
        }
    }

    // to be called before anything that shouldRecomputePath reads may reach further than it did
    public void loosen(final Mob mob) {
        if (!mob.canvas$pathPlaced) {
            return;
        }

        mob.canvas$pathPlaced = false;
        final int spot = mob.canvas$followerSpot;
        this.put(spot, this.mobs[this.loose]);
        this.put(this.loose++, mob);
        if (this.loose << 1 > this.size) {
            this.loosenAll();
        }
    }

    public void findNear(final BlockPos pos, final List<PathNavigation> found) {
        final int placeable = this.loose - this.neverPlaced;
        if (placeable > FEW) {
            this.asked += placeable;
            if (this.asked > (long) this.size * LOOKS_BEFORE_PLACING) {
                this.place();
            }
        }

        // backwards, as the last one takes the place of a removed one
        for (int i = this.loose - 1; i >= 0; --i) {
            final Mob mob = this.mobs[i];
            if (mob.canvas$mayFollowPath()) {
                ask(mob, pos, found);
            } else {
                this.remove(mob);
            }
        }
        if (this.loose == this.size) {
            return;
        }
        for (int entry = this.firstOfChunk.get(ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4)); entry != NONE; entry = this.nextOfChunk[entry]) {
            final Mob mob = this.entries[entry];
            if (mob.canvas$pathPlaced) {
                ask(mob, pos, found);
            }
        }
    }

    private static void ask(final Mob mob, final BlockPos pos, final List<PathNavigation> found) {
        final PathNavigation navigation = mob.getNavigation();
        if (navigation.shouldRecomputePath(pos)) {
            found.add(navigation);
        }
    }

    private void place() {
        this.asked = 0L;
        this.loosenAll();
        for (int i = this.size - 1; i >= 0; --i) {
            final Mob mob = this.mobs[i];
            if (!mob.canvas$mayFollowPath()) {
                this.remove(mob);
            }
        }

        int next = 0;
        while (next < this.loose) {
            final Mob mob = this.mobs[next];
            if (!this.enter(mob)) {
                ++next;
                continue;
            }
            final int spot = --this.loose;
            this.put(next, this.mobs[spot]);
            this.put(spot, mob);
            mob.canvas$pathPlaced = true;
        }
        this.neverPlaced = this.loose;
    }

    // a passenger may answer with the path of its vehicle, and two mobs could share one path
    private boolean enter(final Mob mob) {
        final Path path = mob.getNavigation().getPath();
        if (mob.isPassenger() || path == null || !path.canvas$tell(mob)) {
            return false;
        }
        final Node end = path.getEndNode();
        if (end == null) {
            return true;
        }

        final double middleX = (end.x + mob.getX()) / 2.0;
        final double middleZ = (end.z + mob.getZ()) / 2.0;
        final double reach = Math.max(path.getNodeCount() - path.getNextNodeIndex(), 0) + 1.0;
        final int fromX = Mth.floor(middleX - reach) >> 4;
        final int toX = Mth.floor(middleX + reach) >> 4;
        final int fromZ = Mth.floor(middleZ - reach) >> 4;
        final int toZ = Mth.floor(middleZ + reach) >> 4;
        if ((long) (toX - fromX + 1) * (toZ - fromZ + 1) > MOST_CHUNKS) {
            return false;
        }
        for (int x = fromX; x <= toX; ++x) {
            for (int z = fromZ; z <= toZ; ++z) {
                this.enter(mob, ChunkPos.pack(x, z));
            }
        }
        return true;
    }

    private void enter(final Mob mob, final long chunk) {
        final int entry = this.entryCount++;
        if (entry == this.entries.length) {
            this.entries = Arrays.copyOf(this.entries, entry << 1);
            this.nextOfChunk = Arrays.copyOf(this.nextOfChunk, entry << 1);
        }
        this.entries[entry] = mob;
        this.nextOfChunk[entry] = this.firstOfChunk.put(chunk, entry);
    }

    private void loosenAll() {
        for (int i = this.loose; i < this.size; ++i) {
            this.mobs[i].canvas$pathPlaced = false;
        }
        this.loose = this.size;
        this.neverPlaced = 0;
        Arrays.fill(this.entries, 0, this.entryCount, null);
        this.entryCount = 0;
        this.firstOfChunk.clear();
    }

    private void put(final int spot, final Mob mob) {
        this.mobs[spot] = mob;
        mob.canvas$followerSpot = spot;
    }
}
