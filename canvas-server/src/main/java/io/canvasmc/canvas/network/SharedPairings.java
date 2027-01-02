package io.canvasmc.canvas.network;

import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import java.util.List;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.world.entity.Entity;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * What the entities of a region are shown with while it is looked at who sees them. Nothing of it is kept for longer, as a
 * player who starts to see an entity later has to be shown how it is by then.
 */
@NullMarked
public final class SharedPairings {
    private @Nullable Reference2ObjectOpenHashMap<Entity, SharedPairing> pairings;
    private boolean open;

    /**
     * Shares what is shown until {@link #end()}
     */
    public void start() {
        this.open = true;
        this.pairings = null;
    }

    /**
     * Forgets everything
     */
    public void end() {
        this.open = false;
        this.pairings = null;
    }

    /**
     * Gets what another player was shown the entity with
     *
     * @param entity
     *     the entity
     *
     * @return the packets, or {@code null} if they have to be made
     */
    public @Nullable SharedPairing get(final Entity entity) {
        final SharedPairing pairing = this.pairings == null ? null : this.pairings.get(entity);
        if (pairing == null || !pairing.isCurrent()) {
            return null;
        }
        pairing.repeat();
        return pairing;
    }

    /**
     * Shares the packets with who is shown the entity next
     *
     * @param entity
     *     the entity
     * @param packets
     *     the packets, which don't change anymore
     *
     * @return the packets to send
     */
    public Iterable<Packet<? super ClientGamePacketListener>> share(final Entity entity, final List<Packet<? super ClientGamePacketListener>> packets) {
        if (!this.open) {
            return packets;
        }
        if (this.pairings == null) {
            this.pairings = new Reference2ObjectOpenHashMap<>();
        }
        final SharedPairing pairing = new SharedPairing(entity, packets);
        this.pairings.put(entity, pairing);
        return pairing;
    }
}
