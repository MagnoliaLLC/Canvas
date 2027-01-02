package io.canvasmc.canvas.world.levelgen;

import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;

/**
 * Samples only the layers of a volume something is needed in.
 */
public final class DensityLayers {
    private DensityLayers() {}

    /**
     * Samples the layers in which an input isn't a value everywhere
     *
     * @param sampler
     *     what to sample
     * @param context
     *     the context to sample with
     * @param output
     *     the buffer for the whole volume, in which the other layers are left as they are
     * @param volume
     *     the whole volume
     * @param input
     *     the input for the whole volume
     * @param unused
     *     the value with which nothing is needed
     */
    public static void sampleUnless(
        final DensitySampler sampler, final SamplerContext context, final DensityBuffer output, final DensityVolume volume,
        final DensityBuffer input, final float unused
    ) {
        final int sizeY = volume.sizeY();
        int lowest = sizeY;
        int highest = -1;
        for (int column = 0; column < volume.size(); column += sizeY) {
            for (int y = 0; y < sizeY; y++) {
                if (input.get(column + y) != unused) {
                    lowest = Math.min(lowest, y);
                    highest = Math.max(highest, y);
                }
            }
        }
        sample(sampler, context, output, volume, lowest, highest);
    }

    /**
     * Samples the layers in which an input is anywhere in a range, or out of it
     *
     * @param sampler
     *     what to sample
     * @param context
     *     the context to sample with
     * @param output
     *     the buffer for the whole volume, in which the other layers are left as they are
     * @param volume
     *     the whole volume
     * @param input
     *     the input for the whole volume
     * @param minInclusive
     *     the lowest value in the range
     * @param maxExclusive
     *     the lowest value above the range
     * @param inRange
     *     if it is needed in the range, or else out of it
     */
    public static void sampleIf(
        final DensitySampler sampler, final SamplerContext context, final DensityBuffer output, final DensityVolume volume,
        final DensityBuffer input, final float minInclusive, final float maxExclusive, final boolean inRange
    ) {
        final int sizeY = volume.sizeY();
        int lowest = sizeY;
        int highest = -1;
        for (int column = 0; column < volume.size(); column += sizeY) {
            for (int y = 0; y < sizeY; y++) {
                final float value = input.get(column + y);
                if ((value >= minInclusive && value < maxExclusive) == inRange) {
                    lowest = Math.min(lowest, y);
                    highest = Math.max(highest, y);
                }
            }
        }
        sample(sampler, context, output, volume, lowest, highest);
    }

    private static void sample(
        final DensitySampler sampler, final SamplerContext context, final DensityBuffer output, final DensityVolume volume, final int lowest, final int highest
    ) {
        if (highest < lowest) {
            return;
        }

        final int sizeY = volume.sizeY();
        if (lowest == 0 && highest == sizeY - 1) {
            sampler.sampleVolume(context, output, volume);
            return;
        }

        final int layers = highest - lowest + 1;
        final DensityVolume sampled = new DensityVolume(
            volume.sizeX(), layers, volume.sizeZ(),
            volume.minBlockX(), volume.blockY(lowest), volume.minBlockZ(),
            volume.stepBlockX(), volume.stepBlockY(), volume.stepBlockZ()
        );
        try (ScopedDensityBuffer buffer = context.acquireBuffer(sampled)) {
            sampler.sampleVolume(context, buffer, sampled);
            for (int from = 0, to = lowest; from < sampled.size(); from += layers, to += sizeY) {
                System.arraycopy(buffer.values, from, output.values, to, layers);
            }
        }
    }

    /**
     * Copies what was sampled for a volume if it has all layers of another one
     *
     * @param sampled
     *     what was sampled
     * @param sampledVolume
     *     the volume it was sampled for
     * @param output
     *     the buffer for the other volume
     * @param volume
     *     the other volume
     *
     * @return if it was copied
     */
    public static boolean copy(final DensityBuffer sampled, final DensityVolume sampledVolume, final DensityBuffer output, final DensityVolume volume) {
        final int stepY = volume.stepBlockY();
        final int aboveLowest = volume.minBlockY() - sampledVolume.minBlockY();
        final int lowest = aboveLowest / stepY;
        if (sampledVolume.stepBlockY() != stepY || aboveLowest < 0 || lowest * stepY != aboveLowest || lowest + volume.sizeY() > sampledVolume.sizeY()
            || sampledVolume.sizeX() != volume.sizeX() || sampledVolume.sizeZ() != volume.sizeZ()
            || sampledVolume.minBlockX() != volume.minBlockX() || sampledVolume.minBlockZ() != volume.minBlockZ()
            || sampledVolume.stepBlockX() != volume.stepBlockX() || sampledVolume.stepBlockZ() != volume.stepBlockZ()) {
            return false;
        }

        final int layers = volume.sizeY();
        for (int from = lowest, to = 0; to < volume.size(); from += sampledVolume.sizeY(), to += layers) {
            System.arraycopy(sampled.values, from, output.values, to, layers);
        }
        return true;
    }
}
