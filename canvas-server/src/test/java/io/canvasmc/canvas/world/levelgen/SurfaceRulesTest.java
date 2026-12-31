package io.canvasmc.canvas.world.levelgen;

import java.util.List;
import java.util.Set;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.material.MaterialRuleContext;
import net.minecraft.world.level.levelgen.material.condition.BiomeCondition;
import net.minecraft.world.level.levelgen.material.condition.ConditionEvaluator;
import net.minecraft.world.level.levelgen.material.condition.NotCondition;
import net.minecraft.world.level.levelgen.material.rule.BlockRule;
import net.minecraft.world.level.levelgen.material.rule.ConditionRule;
import net.minecraft.world.level.levelgen.material.rule.RuleEvaluator;
import net.minecraft.world.level.levelgen.material.rule.SequenceRule;
import org.bukkit.support.RegistryHelper;
import org.bukkit.support.environment.VanillaFeature;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Checks that the surface rules left once those that never apply are gone still give the same blocks.
 */
@VanillaFeature
public class SurfaceRulesTest {

    @Test
    public void givesTheBlockTheWholeRuleGives() {
        final Registry<Biome> biomes = RegistryHelper.registryAccess().lookupOrThrow(Registries.BIOME);
        final Holder<Biome> plains = biomes.getOrThrow(Biomes.PLAINS);
        final Holder<Biome> desert = biomes.getOrThrow(Biomes.DESERT);
        final Holder<Biome> ocean = biomes.getOrThrow(Biomes.OCEAN);

        final BiomeCondition isDesert = new BiomeCondition(HolderSet.direct(desert));
        final BiomeCondition isPlains = new BiomeCondition(HolderSet.direct(plains));
        final NotCondition notDesert = new NotCondition(isDesert);
        final NotCondition notPlains = new NotCondition(isPlains);

        final MaterialRuleContext plainsOnly = new MaterialRuleContext(
            null, null,
            new DensityVolume(16, 1, 16, 0, 0, 0, 1, 1, 1),
            null,
            (x, y, z) -> plains,
            Set.of(plains),
            null
        );

        assertSame(ConditionEvaluator.CANVAS$ALWAYS_FALSE, isDesert.compile(plainsOnly));
        assertSame(ConditionEvaluator.CANVAS$ALWAYS_TRUE, isPlains.compile(plainsOnly));
        assertSame(ConditionEvaluator.CANVAS$ALWAYS_TRUE, notDesert.compile(plainsOnly));
        assertSame(ConditionEvaluator.CANVAS$ALWAYS_FALSE, notPlains.compile(plainsOnly));

        final BlockRule sand = new BlockRule(Blocks.SAND.defaultBlockState());
        final BlockRule grass = new BlockRule(Blocks.GRASS_BLOCK.defaultBlockState());
        final BlockRule stone = new BlockRule(Blocks.STONE.defaultBlockState());
        final BlockRule dirt = new BlockRule(Blocks.DIRT.defaultBlockState());

        // the last is never reached
        final SequenceRule nestedSeq = new SequenceRule(List.of(
            new ConditionRule(isDesert, sand),
            new SequenceRule(List.of(
                new ConditionRule(notPlains, dirt),
                new ConditionRule(notDesert, new ConditionRule(isPlains, grass))
            )),
            stone
        ));
        final RuleEvaluator folded = nestedSeq.compile(plainsOnly);
        assertSame(grass, folded);
        assertEquals(Blocks.GRASS_BLOCK.defaultBlockState(), folded.tryApply(0, 64, 0));

        final Holder<Biome>[] current = new Holder[] { plains };
        final MaterialRuleContext mixed = new MaterialRuleContext(
            null, null,
            new DensityVolume(16, 1, 16, 0, 0, 0, 1, 1, 1),
            null,
            (x, y, z) -> current[0],
            Set.of(plains, desert, ocean),
            null
        );
        final SequenceRule mixedSeq = new SequenceRule(List.of(
            new SequenceRule(List.of(
                new ConditionRule(isDesert, new ConditionRule(notPlains, sand)),
                new ConditionRule(isPlains, grass)
            )),
            stone
        ));
        final RuleEvaluator mixedEval = mixedSeq.compile(mixed);

        mixed.updateY(1, 1, 63, 64);
        assertEquals(Blocks.GRASS_BLOCK.defaultBlockState(), mixedEval.tryApply(0, 64, 0));
        assertEquals(Blocks.GRASS_BLOCK.defaultBlockState(), mixedEval.tryApply(0, 64, 0));

        current[0] = desert;
        mixed.updateY(1, 1, 63, 63);
        assertEquals(Blocks.SAND.defaultBlockState(), mixedEval.tryApply(0, 63, 0));

        current[0] = ocean;
        mixed.updateY(1, 1, 63, 62);
        assertEquals(Blocks.STONE.defaultBlockState(), mixedEval.tryApply(0, 62, 0));

        final RuleEvaluator never = new SequenceRule(List.of(new ConditionRule(isDesert, sand))).compile(plainsOnly);
        assertSame(RuleEvaluator.CANVAS$ALWAYS_NULL, never);
        assertNull(never.tryApply(0, 64, 0));
    }
}
