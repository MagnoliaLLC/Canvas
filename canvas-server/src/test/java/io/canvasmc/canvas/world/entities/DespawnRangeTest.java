package io.canvasmc.canvas.world.entities;

import io.papermc.paper.configuration.type.DespawnRange;
import io.papermc.paper.configuration.type.number.IntOr;
import java.util.OptionalInt;
import java.util.Random;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.serialize.SerializationException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that how close the closest player is tells what the exact limits would, where a mob is spared the exact ones.
 */
@Normal
public class DespawnRangeTest {
    private static DespawnRange range(final int horizontal, final int vertical) throws SerializationException {
        final DespawnRange range = new DespawnRange(new IntOr.Default(OptionalInt.of(horizontal)), new IntOr.Default(OptionalInt.of(vertical)), true);
        range.preComputed(32, "test");
        return range;
    }

    private static boolean isOutside(final DespawnRange range, final DespawnRange.Shape shape, final double x, final double y, final double z) {
        return range.shouldDespawn(shape, x * x, y * y, z * z, Math.abs(y));
    }

    @Test
    public void aRoundRangeEndsAtOneDistance() throws SerializationException {
        final DespawnRange range = range(32, 32);
        assertTrue(range.canvas$isRound(DespawnRange.Shape.ELLIPSOID));
        final double past = Math.nextUp(range.canvas$keptWithin());
        final Random random = new Random(1L);
        for (int i = 0; i < 100_000; ++i) {
            final double x = random.nextInt(-80, 81) / 2.0;
            final double y = random.nextInt(-80, 81) / 2.0;
            final double z = random.nextInt(-80, 81) / 2.0;
            assertEquals(x * x + y * y + z * z >= past * past, isOutside(range, DespawnRange.Shape.ELLIPSOID, x, y, z));
        }
        assertFalse(isOutside(range, DespawnRange.Shape.ELLIPSOID, 0.0, 32.0, 0.0));
        assertTrue(32.0 * 32.0 < past * past);
    }

    @Test
    public void anyOtherShapeIsNotRound() throws SerializationException {
        assertFalse(range(32, 32).canvas$isRound(DespawnRange.Shape.CYLINDER));
        assertFalse(range(32, 16).canvas$isRound(DespawnRange.Shape.ELLIPSOID));
        assertFalse(range(16, 32).canvas$isRound(DespawnRange.Shape.ELLIPSOID));
    }

    @Test
    public void nobodyIsOutsideOfARangeItIsKeptWithin() throws SerializationException {
        final Random random = new Random(2L);
        for (int i = 0; i < 100_000; ++i) {
            final DespawnRange range = range(random.nextInt(1, 64), random.nextInt(1, 64));
            final double x = random.nextInt(-80, 81) / 2.0;
            final double y = random.nextInt(-80, 81) / 2.0;
            final double z = random.nextInt(-80, 81) / 2.0;
            if (x * x + y * y + z * z < range.canvas$keptWithin() * range.canvas$keptWithin()) {
                assertFalse(isOutside(range, DespawnRange.Shape.ELLIPSOID, x, y, z));
                assertFalse(isOutside(range, DespawnRange.Shape.CYLINDER, x, y, z));
            }
        }
    }
}
