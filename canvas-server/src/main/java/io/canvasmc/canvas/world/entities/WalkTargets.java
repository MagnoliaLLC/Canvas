package io.canvasmc.canvas.world.entities;

import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.axolotl.Axolotl;
import net.minecraft.world.entity.animal.bee.Bee;
import net.minecraft.world.entity.animal.cow.MushroomCow;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.entity.animal.nautilus.AbstractNautilus;
import net.minecraft.world.entity.animal.turtle.Turtle;
import net.minecraft.world.entity.monster.Enderman;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.monster.Silverfish;
import net.minecraft.world.entity.monster.creaking.Creaking;
import net.minecraft.world.entity.monster.hoglin.Hoglin;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.level.LevelReader;

/**
 * How much mobs can like a position at most, so once they found one they like that much no other is looked at.
 */
public final class WalkTargets {
    private static final double INDIFFERENT = 0.0;
    private static final double DARK = 0.5;
    private static final double FAVORITE = 10.0;
    private static final Map<Class<?>, Double> HIGHEST_BY_OWNER = Map.ofEntries(
        Map.entry(PathfinderMob.class, INDIFFERENT),
        Map.entry(Axolotl.class, INDIFFERENT),
        Map.entry(AbstractNautilus.class, INDIFFERENT),
        Map.entry(Creaking.class, INDIFFERENT),
        Map.entry(Enderman.class, INDIFFERENT),
        Map.entry(Pillager.class, INDIFFERENT),
        Map.entry(Warden.class, INDIFFERENT),
        Map.entry(Monster.class, DARK),
        Map.entry(Animal.class, FAVORITE),
        Map.entry(Bee.class, FAVORITE),
        Map.entry(HappyGhast.class, FAVORITE),
        Map.entry(Hoglin.class, FAVORITE),
        Map.entry(MushroomCow.class, FAVORITE),
        Map.entry(Silverfish.class, FAVORITE),
        Map.entry(Turtle.class, FAVORITE)
    );
    private static final ClassValue<Double> HIGHEST = new ClassValue<>() {
        @Override
        protected Double computeValue(final Class<?> type) {
            try {
                final Class<?> owner = type.getMethod("getWalkTargetValue", BlockPos.class, LevelReader.class).getDeclaringClass();
                return HIGHEST_BY_OWNER.getOrDefault(owner, Double.POSITIVE_INFINITY);
            } catch (final NoSuchMethodException exception) {
                return Double.POSITIVE_INFINITY;
            }
        }
    };

    private WalkTargets() {
    }

    /**
     * Gets the highest value a mob gives any position
     *
     * @param mob
     *     the mob
     *
     * @return the value, which {@link PathfinderMob#getWalkTargetValue(BlockPos)} never exceeds
     */
    public static double highestValue(final PathfinderMob mob) {
        return HIGHEST.get(mob.getClass());
    }
}
