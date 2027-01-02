package io.canvasmc.canvas.world.entities;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that a place answers the same as the entity in it does itself, whatever came and left before.
 */
@Normal
public class EntityBoxesTest {

    private static final int CHUNK_X = -3;
    private static final int CHUNK_Z = 5;
    private static final int SECTIONS = 3;

    private static AABB box(final Random random) {
        if (random.nextInt(50) == 0) {
            return new AABB(Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY);
        }

        final double x = CHUNK_X * 16 - 2 + random.nextInt(40) / 2.0; // on a grid, so boxes touch, some of them outside the chunk
        final double y = random.nextInt(8) / 2.0;
        final double z = CHUNK_Z * 16 - 2 + random.nextInt(40) / 2.0;
        return new AABB(x, y, z, x + random.nextInt(4) / 2.0, y + random.nextInt(4) / 2.0, z + random.nextInt(4) / 2.0);
    }

    @RepeatedTest(10)
    public void answersWhatTheEntityItselfAnswers(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        final EntityBoxes boxes = new EntityBoxes(new CrowdedCells(), CHUNK_X, CHUNK_Z);
        final Map<Integer, Placed> placed = new HashMap<>();
        final List<List<Placed>> sections = new ArrayList<>();
        for (int section = 0; section < SECTIONS; ++section) {
            sections.add(new ArrayList<>());
        }

        for (int step = 0; step < 3000; ++step) {
            final int action = random.nextInt(5);
            if (placed.isEmpty() || action < 2) {
                final Placed added = new Placed(Mockito.mock(Entity.class), random.nextInt(SECTIONS), random.nextBoolean());
                added.box = box(random);
                final int place = boxes.add(added.entity, added.section, added.box, Vec3.ZERO, added.kind(), EntityBoxes.ALIVE);
                assertNull(placed.put(place, added), "the place was taken");
                sections.get(added.section).add(added);
            } else {
                final int place = placed.keySet().stream().skip(random.nextInt(placed.size())).findFirst().orElseThrow();
                if (action == 2) {
                    boxes.remove(place);
                    final Placed removed = placed.remove(place);
                    sections.get(removed.section).remove(removed);
                } else if (action == 3) {
                    placed.get(place).box = box(random);
                    boxes.set(place, placed.get(place).box);
                }
            }

            final AABB searched = box(random);
            final long columns = boxes.columnsOf(searched);
            for (final Map.Entry<Integer, Placed> entry : placed.entrySet()) {
                assertEquals(entry.getValue().box.intersects(searched), boxes.intersects(entry.getKey(), searched));
                assertEquals(entry.getValue().box.intersects(searched), boxes.intersects(entry.getKey(), searched, columns));
                assertEquals(entry.getValue().kind(), boxes.kindAt(entry.getKey()));
            }
            assertEquals(placed.values().stream().anyMatch(one -> one.cow), boxes.holds(kind -> kind.is(EntityTypes.COW)));

            if (boxes.isIndexed(columns)) {
                final int lowest = random.nextInt(SECTIONS);
                final int highest = lowest + random.nextInt(SECTIONS - lowest);
                final List<Entity> expected = sections.subList(lowest, highest + 1).stream()
                    .flatMap(List::stream)
                    .filter(one -> one.box.intersects(searched))
                    .map(one -> one.entity)
                    .toList();
                final List<Entity> found = Arrays.stream(boxes.find(searched, columns, lowest, highest)).mapToObj(boxes::get).toList();
                assertEquals(expected, found);

                final int limit = 1 + random.nextInt(12);
                final int count = boxes.findFirst(searched, columns, lowest, highest, limit);
                assertEquals(Math.min(expected.size(), limit), Math.min(count, limit));
                assertTrue(count == expected.size() || expected.size() >= limit && count == limit + 1, "told a wrong number of them");
                for (int index = 0; index < Math.min(limit, expected.size()); ++index) {
                    assertEquals(expected.get(index), boxes.get(boxes.first(index)));
                }
            }
        }
    }

    private static final class Placed {
        private final Entity entity;
        private final int section;
        private final boolean cow;
        private AABB box;

        private Placed(final Entity entity, final int section, final boolean cow) {
            this.entity = entity;
            this.section = section;
            this.cow = cow;
        }

        private EntityKind kind() {
            return this.cow ? EntityKind.of(Cow.class, EntityTypes.COW) : EntityKind.of(Pig.class, EntityTypes.PIG);
        }
    }
}
