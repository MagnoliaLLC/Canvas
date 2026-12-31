package io.canvasmc.canvas.world.inventory;

import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.PlayerEquipment;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.bukkit.support.environment.VanillaFeature;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that worn stacks tell of their changes, without leading to whoever wears them.
 */
@VanillaFeature
public class StackChangesTest {

    @Test
    public void tellsOfChangesUntilItIsTakenOff() {
        final PlayerEquipment equipment = new PlayerEquipment(null);
        final ItemStack worn = new ItemStack(Items.TORCH, 2);
        equipment.set(EquipmentSlot.OFFHAND, worn);
        assertInstanceOf(StackChanges.class, worn.canvas$holders());

        int version = equipment.canvas$version();
        worn.shrink(1);
        assertTrue(version != equipment.canvas$version());

        version = equipment.canvas$version();
        equipment.set(EquipmentSlot.OFFHAND, new ItemStack(Items.TORCH));
        assertTrue(version != equipment.canvas$version());
        assertNull(worn.canvas$holders());

        version = equipment.canvas$version();
        worn.grow(1);
        assertEquals(version, equipment.canvas$version());

        equipment.clear();
        assertFalse(version == equipment.canvas$version());
    }
}
