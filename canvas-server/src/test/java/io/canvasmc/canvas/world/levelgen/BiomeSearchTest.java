package io.canvasmc.canvas.world.levelgen;

import com.mojang.datafixers.util.Pair;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import net.minecraft.world.level.biome.Climate;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Checks that the biome of a climate is the same without a target point.
 */
@Normal
public class BiomeSearchTest {
    @Test
    public void findsTheSameAsWithATargetPoint() {
        final Random random = new Random(11L);
        final List<Pair<Climate.ParameterPoint, Integer>> values = new ArrayList<>();
        for (int value = 0; value < 700; ++value) {
            values.add(Pair.of(
                new Climate.ParameterPoint(range(random), range(random), range(random), range(random), range(random), range(random), 0L), value
            ));
        }

        final Climate.ParameterList<Integer> list = new Climate.ParameterList<>(values);
        for (int search = 0; search < 20_000; ++search) {
            final Climate.TargetPoint target = Climate.target(
                coordinate(random), coordinate(random), coordinate(random), coordinate(random), coordinate(random), coordinate(random)
            );
            final int found = list.canvas$findValue(
                target.temperature(), target.humidity(), target.continentalness(), target.erosion(), target.depth(), target.weirdness()
            );
            assertEquals(list.findValue(target), found);
            assertEquals(values.get(list.findValueBruteForce(target)).getFirst().fitness(target), values.get(found).getFirst().fitness(target));
        }
    }

    private static Climate.Parameter range(final Random random) {
        final float start = coordinate(random);
        return Climate.Parameter.span(start, Math.min(start + random.nextFloat() * 0.5F, 2.0F));
    }

    private static float coordinate(final Random random) {
        return random.nextFloat() * 4.0F - 2.0F;
    }
}
