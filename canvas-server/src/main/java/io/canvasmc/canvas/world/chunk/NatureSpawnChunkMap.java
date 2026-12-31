package io.canvasmc.canvas.world.chunk;

import ca.spottedleaf.moonrise.common.list.ReferenceList;
import com.destroystokyo.paper.event.entity.PlayerNaturallySpawnCreaturesEvent;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Original code from LeafMC
 * <p>
 * <a
 * href="https://github.com/Winds-Studio/Leaf/blob/ver/1.21.11/leaf-server/src/main/java/org/dreeam/leaf/world/NatureSpawnChunkMap.java">Link
 * to file</a>
 *
 * @author LeafMC
 */
public class NatureSpawnChunkMap {
    private static final int MAX_RADIUS = 8;
    private static final int SIZE_RADIUS = 9;
    private static final int REGION_MASK = 7;
    private static final int REGION_SHIFT = 3;
    // the chunks near enough to one, by radius and where it is in its region, for its region and the ones around that
    private static final long[][][] NEAR = new long[SIZE_RADIUS][1 << (REGION_SHIFT << 1)][];

    static {
        for (int radius = 0; radius < SIZE_RADIUS; radius++) {
            for (int local = 0; local < NEAR[radius].length; local++) {
                NEAR[radius][local] = near(radius, local & REGION_MASK, local >> REGION_SHIFT);
            }
        }
    }

    private static long[] near(final int radius, final int localX, final int localZ) {
        final long[] near = new long[3 * 3];
        for (int dz = -radius; dz <= radius; dz++) {
            for (int dx = -radius; dx <= radius; dx++) {
                if (dx * dx + dz * dz <= radius * radius) {
                    final int x = localX + dx;
                    final int z = localZ + dz;
                    near[((z >> REGION_SHIFT) + 1) * 3 + (x >> REGION_SHIFT) + 1] |= bit(x, z);
                }
            }
        }
        return near;
    }

    private static long bit(final int chunkX, final int chunkZ) {
        return 1L << ((chunkZ & REGION_MASK) << REGION_SHIFT | chunkX & REGION_MASK);
    }

    private final LongArrayList[] centersByRadius;
    private final Long2LongOpenHashMap regionBitSets;

    public NatureSpawnChunkMap() {
        this.centersByRadius = new LongArrayList[SIZE_RADIUS];
        for (int i = 0; i < SIZE_RADIUS; i++) {
            this.centersByRadius[i] = new LongArrayList();
        }
        this.regionBitSets = new Long2LongOpenHashMap();
    }

    public void clear() {
        for (LongArrayList chunkPosition : this.centersByRadius) {
            chunkPosition.clear();
        }
        this.regionBitSets.clear();
    }

    public void addPlayer(ServerPlayer player) {
        if (player.isSpectator()) {
            return;
        }
        PlayerNaturallySpawnCreaturesEvent event = player.playerNaturallySpawnedEvent;
        if (event == null || event.isCancelled()) {
            return;
        }
        int range = event.getSpawnRadius();
        if (range > MAX_RADIUS) {
            range = MAX_RADIUS;
        }
        else if (range < 0) {
            return;
        }
        this.add(range, player.chunkPosition().longKey());
    }

    void add(final int radius, final long center) {
        this.centersByRadius[radius].add(center);
    }

    public void build() {
        for (int index = 0; index < SIZE_RADIUS; index++) {
            buildBy(index);
        }
    }

    private void buildBy(int index) {
        LongArrayList list = this.centersByRadius[index];
        int centersSize = deduplicate(list);
        if (centersSize == 0) {
            return;
        }
        long[] centersRaw = list.elements();
        for (int i = 0; i < centersSize; i++) {
            final int centerX = ChunkPos.getX(centersRaw[i]);
            final int centerZ = ChunkPos.getZ(centersRaw[i]);
            final long[] near = NEAR[index][(centerZ & REGION_MASK) << REGION_SHIFT | centerX & REGION_MASK];
            for (int region = 0; region < near.length; region++) {
                if (near[region] != 0L) {
                    final long regionKey = ChunkPos.pack((centerX >> REGION_SHIFT) + region % 3 - 1, (centerZ >> REGION_SHIFT) + region / 3 - 1);
                    this.regionBitSets.mergeLong(regionKey, near[region], (one, other) -> one | other);
                }
            }
        }
    }

    private int deduplicate(LongArrayList list) {
        int n = list.size();
        if (n == 0) {
            return 0;
        }
        list.unstableSort(null);
        long[] centersRaw = list.elements();
        int size = 0;
        for (int i = 1; i < n; i++) {
            long current = centersRaw[i];
            long last = centersRaw[size];
            if (current != last) {
                size++;
                centersRaw[size] = current;
            }
        }
        return size + 1;
    }

    public void collectSpawningChunks(ReferenceList<LevelChunk> chunks, List<LevelChunk> out) {
        LevelChunk[] raw = chunks.getRawDataUnchecked();
        for (int i = 0, length = chunks.size(); i < length; i++) {
            LevelChunk chunk = raw[i];
            if (contains(chunk.locX, chunk.locZ)) {
                out.add(chunk);
            }
        }
    }

    public boolean contains(int chunkX, int chunkZ) {
        int regionX = chunkX >> REGION_SHIFT;
        int regionZ = chunkZ >> REGION_SHIFT;
        long bitset = this.regionBitSets.get(ChunkPos.pack(regionX, regionZ));
        return (bitset & bit(chunkX, chunkZ)) != 0L;
    }
}
