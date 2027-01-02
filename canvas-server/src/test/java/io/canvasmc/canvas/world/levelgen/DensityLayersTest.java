package io.canvasmc.canvas.world.levelgen;

import com.mojang.serialization.MapCodec;
import it.unimi.dsi.fastutil.floats.FloatList;
import java.util.List;
import net.minecraft.util.Interval;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.DfRewriteRule;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.generator.ConstantFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.IntervalSelectFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.LerpFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.RangeChoiceFunction;
import org.bukkit.support.environment.VanillaFeature;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that a choice samples only the layers it uses and still gives what sampling each block on its own gives.
 */
@VanillaFeature
public class DensityLayersTest {
    private static final DensityVolume VOLUME = new DensityVolume(4, 32, 4, -8, -64, 16, 4, 8, 4);

    private final Noise below = new Noise(3);
    private final Noise between = new Noise(5);
    private final Noise above = new Noise(7);

    @Test
    public void choosesByRange() {
        assertGivesTheSame(new RangeChoiceFunction(new Height(), 0.25F, 0.5F, this.between, this.above));
        assertEquals(8 * 16, this.between.sampled);
        assertEquals(32 * 16, this.above.sampled);
    }

    @Test
    public void choosesByThreshold() {
        assertGivesTheSame(new IntervalSelectFunction(new Height(), FloatList.of(0.25F), List.of(this.below, this.above)));
        assertEquals(8 * 16, this.below.sampled);
        assertEquals(24 * 16, this.above.sampled);
    }

    @Test
    public void choosesByThresholds() {
        assertGivesTheSame(new IntervalSelectFunction(new Height(), FloatList.of(0.25F, 0.5F), List.of(this.below, this.between, this.above)));
        assertEquals(8 * 16, this.below.sampled);
        assertEquals(8 * 16, this.between.sampled);
        assertEquals(16 * 16, this.above.sampled);
    }

    @Test
    public void choosesByNoise() {
        assertGivesTheSame(new RangeChoiceFunction(new Noise(11), -0.2F, 0.3F, this.between, this.above));
        assertGivesTheSame(new IntervalSelectFunction(new Noise(13), FloatList.of(0.1F), List.of(this.below, this.above)));
        assertGivesTheSame(new IntervalSelectFunction(new Noise(17), FloatList.of(-0.4F, 0.4F), List.of(this.below, this.between, this.above)));
    }

    @Test
    public void interpolates() {
        final DensityFunction alpha = new RangeChoiceFunction(new Height(), 0.25F, 0.5F, new Height(), new ConstantFunction(0.0F));
        assertGivesTheSame(new LerpFunction(alpha, this.below, this.above));
        assertEquals(32 * 16, this.below.sampled);
        assertEquals(8 * 16, this.above.sampled);
        assertGivesTheSame(new LerpFunction(alpha, new ConstantFunction(0.3F), this.above));
        assertGivesTheSame(new LerpFunction(new RangeChoiceFunction(new Height(), 0.25F, 0.5F, new Height(), new ConstantFunction(1.0F)), this.below, new ConstantFunction(0.3F)));
    }

    @Test
    public void copiesLayersOfTheSameGrid() {
        final SamplerContext context = SamplerContext.EMPTY_UNCACHED;
        final DensityBuffer sampled = DensityBuffer.createUnpooled(VOLUME.size());
        this.below.sampleVolume(context, sampled, VOLUME);

        final DensityVolume layers = new DensityVolume(4, 5, 4, -8, -64 + 3 * 8, 16, 4, 8, 4);
        final DensityBuffer expected = DensityBuffer.createUnpooled(layers.size());
        this.below.sampleVolume(context, expected, layers);
        final DensityBuffer copied = DensityBuffer.createUnpooled(layers.size());
        assertTrue(DensityLayers.copy(sampled, VOLUME, copied, layers));
        for (int i = 0; i < layers.size(); i++) {
            assertEquals(expected.get(i), copied.get(i));
        }

        assertFalse(DensityLayers.copy(sampled, VOLUME, copied, new DensityVolume(4, 5, 4, -8, -72, 16, 4, 8, 4)));
        assertFalse(DensityLayers.copy(sampled, VOLUME, copied, new DensityVolume(4, 5, 4, -8, -60, 16, 4, 8, 4)));
        assertFalse(DensityLayers.copy(sampled, VOLUME, copied, new DensityVolume(4, 5, 4, -8, -64 + 28 * 8, 16, 4, 8, 4)));
        assertFalse(DensityLayers.copy(sampled, VOLUME, copied, new DensityVolume(4, 5, 4, -4, -64, 16, 4, 8, 4)));
        assertFalse(DensityLayers.copy(sampled, VOLUME, copied, new DensityVolume(4, 5, 4, -8, -64, 16, 4, 4, 4)));
    }

    private static void assertGivesTheSame(final DensityFunction function) {
        final SamplerContext context = SamplerContext.EMPTY_UNCACHED;
        final DensitySampler sampler = function.compileSampler(null);
        final DensityBuffer actual = DensityBuffer.createUnpooled(VOLUME.size());
        sampler.sampleVolume(context, actual, VOLUME);
        final DensityBuffer expected = DensityBuffer.createUnpooled(VOLUME.size());
        DensitySampler.sampleVolumeNaive(context, expected, VOLUME, sampler);
        for (int i = 0; i < VOLUME.size(); i++) {
            assertEquals(expected.get(i), actual.get(i));
        }
    }

    /**
     * Goes from zero at the bottom of the volume to one at its top.
     */
    private static final class Height extends Input {
        @Override
        public float sampleValue(final SamplerContext context, final int blockX, final int blockY, final int blockZ) {
            return (blockY - VOLUME.minBlockY()) / (float) (VOLUME.sizeY() * VOLUME.stepBlockY());
        }
    }

    /**
     * Gives a different value for each block.
     */
    private static final class Noise extends Input {
        private final int seed;

        private Noise(final int seed) {
            this.seed = seed;
        }

        @Override
        public float sampleValue(final SamplerContext context, final int blockX, final int blockY, final int blockZ) {
            return (float) Math.sin(blockX * 0.37 * this.seed + blockY * 0.11 + blockZ * 1.3);
        }
    }

    private abstract static class Input implements DensityFunction, DensitySampler {
        int sampled;

        @Override
        public void sampleVolume(final SamplerContext context, final DensityBuffer outputBuffer, final DensityVolume volume) {
            this.sampled += volume.size();
            DensitySampler.sampleVolumeNaive(context, outputBuffer, volume, this);
        }

        @Override
        public DensitySampler compileSampler(final CompileContext context) {
            return this;
        }

        @Override
        public DensityFunction rewriteChildren(final DfRewriteRule rule) {
            return this;
        }

        @Override
        public Interval range() {
            return Interval.of(-1.0F, 1.0F);
        }

        @Override
        public int domainAxes() {
            return ALL_AXES;
        }

        @Override
        public MapCodec<? extends DensityFunction> codec() {
            throw new UnsupportedOperationException();
        }
    }
}
