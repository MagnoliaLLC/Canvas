package io.canvasmc.canvas.world.levelgen;

import com.mojang.datafixers.util.Pair;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Function;
import net.minecraft.world.level.biome.Climate;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Checks that searching the biomes of a column once finds the same as searching each place on its own.
 */
@Normal
public class BiomeSearchTest {
    @Test
    public void findsTheSameWithFewDepths() {
        final Climate.Parameter[] depths = {
            Climate.Parameter.point(0.0F), Climate.Parameter.point(1.0F), Climate.Parameter.span(0.2F, 0.9F), Climate.Parameter.point(1.1F)
        };
        assertFindsTheSame(random -> depths[random.nextInt(depths.length)]);
    }

    @Test
    public void findsTheSameWithManyDepths() {
        assertFindsTheSame(BiomeSearchTest::range);
    }

    private static void assertFindsTheSame(final Function<Random, Climate.Parameter> depths) {
        final Random random = new Random(11L);
        final List<Pair<Climate.ParameterPoint, Integer>> values = new ArrayList<>();
        for (int value = 0; value < 700; ++value) {
            values.add(Pair.of(
                new Climate.ParameterPoint(range(random), range(random), range(random), range(random), depths.apply(random), range(random), 0L), value
            ));
        }

        final Climate.ParameterList<Integer> list = new Climate.ParameterList<>(values);
        final Climate.ParameterList<Integer> expected = new Climate.ParameterList<>(values);
        for (int chunk = 0; chunk < 200; ++chunk) {
            final Climate.RTree<Integer>.ColumnSearch search = list.canvas$searchColumns(4);
            final Climate.TargetPoint[] columns = new Climate.TargetPoint[4];
            for (int column = 0; column < columns.length; ++column) {
                columns[column] = target(random);
            }

            for (int place = 0; place < 100; ++place) {
                final int column = random.nextInt(columns.length);
                if (random.nextInt(50) == 0) {
                    columns[column] = target(random);
                }

                final Climate.TargetPoint at = columns[column];
                final Climate.TargetPoint target = new Climate.TargetPoint(
                    at.temperature(), at.humidity(), at.continentalness(), at.erosion(), Climate.quantizeCoord(coordinate(random)), at.weirdness()
                );
                final int found = search.find(
                    column, target.temperature(), target.humidity(), target.continentalness(), target.erosion(), target.depth(), target.weirdness()
                );
                assertEquals(expected.findValue(target), found);
                assertEquals(values.get(list.findValueBruteForce(target)).getFirst().fitness(target), values.get(found).getFirst().fitness(target));
            }
        }
    }

    private static Climate.TargetPoint target(final Random random) {
        return Climate.target(
            coordinate(random), coordinate(random), coordinate(random), coordinate(random), coordinate(random), coordinate(random)
        );
    }

    private static Climate.Parameter range(final Random random) {
        final float start = coordinate(random);
        return Climate.Parameter.span(start, Math.min(start + random.nextFloat() * 0.5F, 2.0F));
    }

    private static float coordinate(final Random random) {
        return random.nextFloat() * 4.0F - 2.0F;
    }
}
