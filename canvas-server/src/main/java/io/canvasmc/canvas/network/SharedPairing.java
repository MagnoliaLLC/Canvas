package io.canvasmc.canvas.network;

import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.LivingEntity;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * The packets which show an entity to all players who start to see it at once.
 */
@NullMarked
public final class SharedPairing extends KeptFrames implements Iterable<Packet<? super ClientGamePacketListener>> {
    private final List<Packet<? super ClientGamePacketListener>> packets;
    private final Entity entity;
    private final List<Entity> passengers;
    private final @Nullable Entity vehicle;
    private final @Nullable Entity leashHolder;
    private final int attributes;
    private volatile boolean repeated;

    SharedPairing(final Entity entity, final List<Packet<? super ClientGamePacketListener>> packets) {
        this.packets = packets;
        this.entity = entity;
        this.passengers = entity.getPassengers();
        this.vehicle = entity.getVehicle();
        this.leashHolder = leashHolder(entity);
        this.attributes = attributes(entity);
    }

    private static @Nullable Entity leashHolder(final Entity entity) {
        return entity instanceof final Leashable leashable ? leashable.getLeashHolder() : null;
    }

    private static int attributes(final Entity entity) {
        return entity instanceof final LivingEntity living ? living.getAttributes().canvas$modifications() : 0;
    }

    /**
     * Gets if the entity would still be shown with the same packets, which a plugin told of a viewer may have changed
     *
     * @return {@code true} if it would, {@code false} otherwise
     */
    boolean isCurrent() {
        return !this.entity.isRemoved()
            && this.entity.getVehicle() == this.vehicle
            && this.entity.getPassengers().equals(this.passengers)
            && Objects.equals(leashHolder(this.entity), this.leashHolder)
            && attributes(this.entity) == this.attributes;
    }

    void repeat() {
        if (!this.repeated) {
            this.repeated = true;
        }
    }

    /**
     * Gets if more than one player is sent the packets
     *
     * @return {@code true} if so, {@code false} otherwise
     */
    boolean isRepeated() {
        return this.repeated;
    }

    @Override
    public Iterator<Packet<? super ClientGamePacketListener>> iterator() {
        return this.packets.iterator();
    }
}
