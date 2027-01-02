package io.canvasmc.canvas.world.entities;

import java.util.Arrays;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.jspecify.annotations.Nullable;

/**
 * What an entity is from its creation on, its class and its type. Whatever is asked about these alone has one answer for
 * all entities of a kind, so a crowd is asked once.
 */
public final class EntityKind {
    private static final ClassValue<Kinds> KINDS = new ClassValue<>() {
        @Override
        protected Kinds computeValue(final Class<?> entityClass) {
            return new Kinds(entityClass);
        }
    };

    private final Class<?> entityClass;
    private final EntityType<?> type;
    private final boolean tellsLife;

    private EntityKind(final Class<?> entityClass, final EntityType<?> type) {
        this.entityClass = entityClass;
        this.type = type;
        // a plugin's own class may set what it likes
        this.tellsLife = LivingEntity.class.isAssignableFrom(entityClass) && !Player.class.isAssignableFrom(entityClass)
            && entityClass.getClassLoader() == LivingEntity.class.getClassLoader()
            && !overrides(entityClass, "isAlive") && !overrides(entityClass, "getHealth");
    }

    private static boolean overrides(final Class<?> entityClass, final String method) {
        for (Class<?> current = entityClass; current != LivingEntity.class; current = current.getSuperclass()) {
            try {
                current.getDeclaredMethod(method);
                return true;
            } catch (final NoSuchMethodException ignored) {
                // the one above may
            }
        }
        return false;
    }

    /**
     * Gets the kind of an entity
     *
     * @param entityClass
     *     its class
     * @param type
     *     its type
     *
     * @return the kind, the same instance for everything of it
     */
    public static EntityKind of(final Class<? extends Entity> entityClass, final EntityType<?> type) {
        return KINDS.get(entityClass).of(type);
    }

    /**
     * Gets if whether one of these is alive follows from its health and its death alone
     *
     * @return {@code true} if it does, {@code false} if each has to be asked
     */
    public boolean tellsLife() {
        return this.tellsLife;
    }

    /**
     * Gets if these are of a type
     *
     * @param type
     *     the type
     *
     * @return {@code true} if they are, {@code false} otherwise
     */
    public boolean is(final EntityType<?> type) {
        return this.type == type;
    }

    /**
     * Gets if the type of these has a tag now, which a reload may change
     *
     * @param tag
     *     the tag
     *
     * @return {@code true} if it has, {@code false} otherwise
     */
    public boolean is(final TagKey<EntityType<?>> tag) {
        return this.type.builtInRegistryHolder().is(tag);
    }

    /**
     * Gets if these are instances of a class
     *
     * @param superclass
     *     the class or interface
     *
     * @return {@code true} if they are, {@code false} otherwise
     */
    public boolean isA(final Class<?> superclass) {
        return superclass.isAssignableFrom(this.entityClass);
    }

    /**
     * Gets if these are instances of a class and none below it
     *
     * @param entityClass
     *     the class
     *
     * @return {@code true} if they are, {@code false} otherwise
     */
    public boolean isExactly(final Class<?> entityClass) {
        return this.entityClass == entityClass;
    }

    public EntityType<?> type() {
        return this.type;
    }

    @Override
    public String toString() {
        return this.entityClass.getSimpleName() + "[" + this.type + "]";
    }

    // nearly every class has a single type
    private static final class Kinds {
        private final Class<?> entityClass;
        private volatile @Nullable EntityKind[] kinds = new EntityKind[0];

        private Kinds(final Class<?> entityClass) {
            this.entityClass = entityClass;
        }

        private EntityKind of(final EntityType<?> type) {
            final EntityKind known = find(this.kinds, type);
            return known == null ? this.add(type) : known;
        }

        private synchronized EntityKind add(final EntityType<?> type) {
            final @Nullable EntityKind[] kinds = this.kinds;
            final EntityKind known = find(kinds, type);
            if (known != null) {
                return known;
            }

            final EntityKind kind = new EntityKind(this.entityClass, type);
            final @Nullable EntityKind[] more = Arrays.copyOf(kinds, kinds.length + 1);
            more[kinds.length] = kind;
            this.kinds = more;
            return kind;
        }

        private static @Nullable EntityKind find(final @Nullable EntityKind[] kinds, final EntityType<?> type) {
            for (final EntityKind kind : kinds) {
                if (kind.type == type) {
                    return kind;
                }
            }
            return null;
        }
    }
}
