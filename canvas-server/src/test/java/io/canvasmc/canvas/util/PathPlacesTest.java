package io.canvasmc.canvas.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.PathType;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.Test;

@Normal
public class PathPlacesTest {

    @Test
    public void remembersWhatOneSearchFoundOutAndNothingOfTheLast() {
        final Random random = new Random(41);
        final PathPlaces places = new PathPlaces();
        final PathType[] types = PathType.values();
        for (int search = 0; search < 60; search++) {
            final Map<Long, PathType> knownTypes = new HashMap<>();
            final Map<Long, Double> knownFloors = new HashMap<>();
            final Map<Long, Node> knownNodes = new HashMap<>();
            final int side = 4 + random.nextInt(28);
            for (int step = 0, steps = random.nextInt(30_000); step < steps; step++) {
                final int x = random.nextInt(side) - 16;
                final int y = random.nextInt(side) - 16;
                final int z = random.nextInt(side) - 16;
                final long position = BlockPos.asLong(x, y, z);
                assertEquals(knownTypes.get(position), places.type(position));
                assertEquals(knownFloors.getOrDefault(position, Double.NaN), places.floor(position));
                assertSame(knownNodes.get(position), places.node(position));
                switch (random.nextInt(4)) {
                    case 0 -> {
                        final PathType type = types[random.nextInt(types.length)];
                        places.type(position, type);
                        knownTypes.put(position, type);
                    }
                    case 1 -> {
                        final double floor = random.nextDouble();
                        places.floor(position, floor);
                        knownFloors.put(position, floor);
                    }
                    case 2 -> {
                        final Node node = new Node(x, y, z);
                        places.node(position, node);
                        knownNodes.put(position, node);
                    }
                    default -> {}
                }
            }
            places.clear();
        }
        assertNull(places.type(BlockPos.asLong(0, 0, 0)));
    }

    @Test
    public void keepsAllButTheNodesForASearchThatFollowsAtOnce() {
        final Random random = new Random(43);
        final PathPlaces places = new PathPlaces();
        final PathType[] types = PathType.values();
        for (int kept = 0; kept < 20; kept++) {
            final Map<Long, PathType> knownTypes = new HashMap<>();
            final Map<Long, Double> knownFloors = new HashMap<>();
            final int side = 4 + random.nextInt(13);
            for (int search = 0; search < 10; search++) {
                final Map<Long, Node> knownNodes = new HashMap<>();
                for (int step = 0, steps = random.nextInt(4_000); step < steps; step++) {
                    final int x = random.nextInt(side) - 8;
                    final int y = random.nextInt(side) - 8;
                    final int z = random.nextInt(side) - 8;
                    final long position = BlockPos.asLong(x, y, z);
                    assertEquals(knownTypes.get(position), places.type(position));
                    assertEquals(knownFloors.getOrDefault(position, Double.NaN), places.floor(position));
                    assertSame(knownNodes.get(position), places.node(position));
                    if (random.nextBoolean()) {
                        final Node node = new Node(x, y, z);
                        places.node(position, node);
                        knownNodes.put(position, node);
                    }
                    if (random.nextBoolean()) {
                        final PathType type = types[random.nextInt(types.length)];
                        places.type(position, type);
                        knownTypes.put(position, type);
                        places.floor(position, step);
                        knownFloors.put(position, (double) step);
                    }
                }
                places.forgetNodes();
            }
            places.clear();
        }
    }
}
