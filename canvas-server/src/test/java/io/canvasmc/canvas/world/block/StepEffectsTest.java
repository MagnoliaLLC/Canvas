package io.canvasmc.canvas.world.block;

import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Blocks;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Checks which blocks do something to what stands on them, so that a new one is noticed.
 */
@Normal
public class StepEffectsTest {

    @Test
    public void tellsBlocksWithStepEffects() {
        final Set<String> found = BuiltInRegistries.BLOCK.stream().filter(StepEffects::mayHave).map(block -> block.getClass().getSimpleName()).collect(Collectors.toSet());

        assertEquals(Set.of("BrittleIceBlock", "MagmaBlock", "RedStoneOreBlock", "SculkSensorBlock", "CalibratedSculkSensorBlock", "SculkShriekerBlock", "SlimeBlock", "TurtleEggBlock"), found);
        assertEquals(false, StepEffects.mayHave(Blocks.STONE));
    }
}
