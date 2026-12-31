package io.canvasmc.canvas.world.chunk;

import java.util.Random;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.PositionalRandomFactory;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Checks that the random number of a position is the one its random source starts with, as the terrain depends on it.
 */
@Normal
public class PositionalRandomTest {
    @Test
    public void isTheFirstOfTheSource() {
        final Random random = new Random(7L);
        for (int factories = 0; factories < 50; ++factories) {
            final PositionalRandomFactory factory = new XoroshiroRandomSource(random.nextLong()).forkPositional();
            for (int positions = 0; positions < 2_000; ++positions) {
                final int x = random.nextInt(-30_000_000, 30_000_000);
                final int y = random.nextInt(-2_048, 2_048);
                final int z = random.nextInt(-30_000_000, 30_000_000);
                assertEquals(factory.at(x, y, z).nextFloat(), factory.canvas$floatAt(x, y, z));
            }
        }
    }

    @Test
    public void isTheFirstOfASourceWithoutASeed() {
        final PositionalRandomFactory factory = new XoroshiroRandomSource.XoroshiroPositionalRandomFactory(Mth.getSeed(1, 2, 3), 0L);
        assertEquals(new XoroshiroRandomSource(0L, 0L).nextFloat(), factory.canvas$floatAt(1, 2, 3));
        assertEquals(factory.at(1, 2, 3).nextFloat(), factory.canvas$floatAt(1, 2, 3));
    }

    @Test
    public void forgetsTheSecondGaussianWithANewSeed() {
        final RandomSource random = new XoroshiroRandomSource(5L);
        random.setSeed(9L); // before it was asked for one
        final double first = random.nextGaussian();
        final double second = random.nextGaussian();
        random.setSeed(9L);
        assertEquals(first, random.nextGaussian());
        random.setSeed(9L); // with the second one left
        assertEquals(first, random.nextGaussian());
        assertEquals(second, random.nextGaussian());
    }
}
