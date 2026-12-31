package io.canvasmc.canvas.world.inventory;

import java.util.Arrays;
import net.minecraft.world.item.Item;

/**
 * Tells which items do something when ticked in an inventory.
 */
public final class InventoryTicks {

    private static final ClassValue<Boolean> OVERRIDDEN = new ClassValue<>() {
        @Override
        protected Boolean computeValue(final Class<?> type) {
            for (Class<?> current = type; current != Item.class; current = current.getSuperclass()) {
                if (Arrays.stream(current.getDeclaredMethods()).anyMatch(method -> method.getName().equals("inventoryTick"))) {
                    return true;
                }
            }
            return false;
        }
    };

    private InventoryTicks() {
    }

    public static boolean of(final Item item) {
        return OVERRIDDEN.get(item.getClass());
    }
}
