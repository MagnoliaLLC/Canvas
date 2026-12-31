package io.canvasmc.canvas.world.chunk;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Checks that mobs may spawn in exactly the chunks near enough to a player.
 */
@Normal
public class NatureSpawnChunkMapTest {
    private static final int REACH = 40;

    private record Center(int radius, int x, int z) {}

    @RepeatedTest(8)
    public void containsWhatIsNearEnough(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        final int middleX = random.nextInt(-1_000_000, 1_000_000);
        final int middleZ = random.nextInt(-1_000_000, 1_000_000);
        final NatureSpawnChunkMap map = new NatureSpawnChunkMap();
        for (int round = 0; round < 50; ++round) {
            final List<Center> centers = new ArrayList<>();
            for (int i = random.nextInt(20); i > 0; --i) {
                final Center center = new Center(random.nextInt(9), middleX + random.nextInt(-30, 31), middleZ + random.nextInt(-30, 31));
                centers.add(center);
                map.add(center.radius(), ChunkPos.pack(center.x(), center.z()));
            }
            map.build();
            for (int z = middleZ - REACH; z <= middleZ + REACH; ++z) {
                for (int x = middleX - REACH; x <= middleX + REACH; ++x) {
                    final int chunkX = x;
                    final int chunkZ = z;
                    assertEquals(centers.stream().anyMatch(center -> Mth.square(chunkX - center.x()) + Mth.square(chunkZ - center.z()) <= Mth.square(center.radius())), map.contains(ChunkPos.pack(x, z)));
                }
            }
            map.clear();
        }
    }
}
