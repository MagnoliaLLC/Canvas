package io.canvasmc.canvas.world.waypoints;

import io.canvasmc.canvas.world.entities.ChunkViewers;
import io.canvasmc.canvas.world.entities.ViewerSlots;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundTrackedWaypointPacket;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.waypoints.WaypointTransmitter;
import org.jspecify.annotations.Nullable;

/**
 * The players of its own region that a player is shown to at its block or its chunk, by {@link ViewerSlots} slot. Where the
 * player went is worked out and written down once for all of them.
 *
 * @implNote What is shown when follows {@link WaypointTransmitter.EntityBlockConnection} and
 *     {@link WaypointTransmitter.EntityChunkConnection}. A client that has the player itself shows it wherever it sees it, as
 *     long as that is at most 3 blocks from the block it was told, so it is only told another one before it gets that far.
 */
public final class WaypointAudience {
    static final double UNLIMITED = 1 << 20; // blocks, no region is as wide
    private static final int UNTOLD_STEPS = 2;
    private static final long[] NOBODY = new long[0];

    private final ServerPlayer source;
    private @Nullable ViewerSlots viewers; // whose slots the words are of
    private long[] atBlock = NOBODY;
    private long[] atChunk = NOBODY;
    private long[] seeing = NOBODY; // of those at the block, who has the player itself and may only know the seen block
    private int size;
    private int slot = -1;
    private int steps;
    private BlockPos block = BlockPos.ZERO;
    private BlockPos seenBlock = BlockPos.ZERO;
    private ChunkPos chunk = ChunkPos.ZERO;

    public WaypointAudience(final ServerPlayer source) {
        this.source = source;
    }

    /**
     * Takes over showing the source to the receiver, which was just told where it is
     *
     * @param receiver
     *     the receiver
     * @param slot
     *     the source's slot
     * @param steps
     *     the {@link WaypointSlots#steps(int) steps} up to where it is
     * @param atBlock
     *     whether it is shown at its block, not its chunk
     *
     * @return {@code true} if the receiver is followed from now on, {@code false} if it can't be
     */
    boolean add(final ServerPlayer receiver, final int slot, final int steps, final boolean atBlock) {
        final ViewerSlots viewers = this.source.canvas$viewerSlots;
        if (viewers == null || receiver.canvas$viewerSlots != viewers) {
            return false;
        }

        final BlockPos block = this.source.blockPosition();
        final ChunkPos chunk = this.source.chunkPosition();
        if (this.size == 0) {
            this.viewers = viewers;
            this.slot = slot;
            this.steps = steps;
            this.block = block;
            this.seenBlock = block;
            this.chunk = chunk;
        } else if (this.viewers != viewers || this.slot != slot || !this.block.equals(block) || !this.chunk.equals(chunk)) {
            return false;
        }

        this.fit(viewers.words());
        final int viewer = receiver.canvas$viewerSlot;
        (atBlock ? this.atBlock : this.atChunk)[viewer >>> 6] |= 1L << viewer;
        ++this.size;
        return true;
    }

    /**
     * Has the receiver look after what it is shown of the source by itself again
     *
     * @param receiver
     *     the receiver
     */
    void giveBack(final ServerPlayer receiver) {
        this.giveBack(receiver, receiver.canvas$viewerSlot);
    }

    private void giveBack(final ServerPlayer receiver, final int viewer) {
        final int word = viewer >>> 6;
        final long bit = 1L << viewer;
        if (word >= this.atBlock.length || ((this.atBlock[word] | this.atChunk[word]) & bit) == 0L) {
            return;
        }

        final boolean atBlock = (this.atBlock[word] & bit) != 0L;
        // it is told the block again if it may only know the seen one
        final int known = (this.seeing[word] & bit) != 0L && !this.seenBlock.equals(this.block) ? this.steps - 2 : this.steps;
        this.atBlock[word] &= ~bit;
        this.atChunk[word] &= ~bit;
        this.seeing[word] &= ~bit;
        --this.size;
        receiver.canvas$waypoints.takeBack(this.slot, this.source, atBlock, known, this.chunk.pack());
    }

    /**
     * Follows the players out of the region they were in, which was split or became part of another
     */
    public void changeRegion() {
        final ViewerSlots left = this.viewers;
        final ViewerSlots entered = this.source.canvas$viewerSlots;
        if (this.size == 0) {
            this.viewers = null; // the region it was in is gone, and holds on to everyone who was there
            return;
        }
        if (left == entered) {
            return;
        }

        final int words = entered == null ? 0 : entered.words();
        final long[] atBlock = new long[words];
        final long[] atChunk = new long[words];
        final long[] seeing = new long[words];
        for (int word = 0; word < this.atBlock.length; ++word) {
            for (long shown = this.atBlock[word] | this.atChunk[word]; shown != 0L; shown &= shown - 1L) {
                final int viewer = (word << 6) + Long.numberOfTrailingZeros(shown);
                final ServerPlayer receiver = left.player(viewer);
                if (entered == null || receiver.canvas$viewerSlots != entered) {
                    this.giveBack(receiver, viewer);
                    continue;
                }

                final int now = receiver.canvas$viewerSlot;
                atBlock[now >>> 6] |= (this.atBlock[word] >>> viewer & 1L) << now;
                atChunk[now >>> 6] |= (this.atChunk[word] >>> viewer & 1L) << now;
                seeing[now >>> 6] |= (this.seeing[word] >>> viewer & 1L) << now;
            }
        }

        this.viewers = entered;
        this.atBlock = atBlock;
        this.atChunk = atChunk;
        this.seeing = seeing;
    }

    /**
     * Has every receiver look after what it is shown of the source by itself again
     */
    public void disband() {
        for (int word = 0; this.size != 0 && word < this.atBlock.length; ++word) {
            for (long shown = this.atBlock[word] | this.atChunk[word]; shown != 0L; shown &= shown - 1L) {
                final int viewer = (word << 6) + Long.numberOfTrailingZeros(shown);
                this.giveBack(this.viewers.player(viewer), viewer);
            }
        }
        this.viewers = null;
    }

    /**
     * Has the player leave the audience, for one that leaves the region
     *
     * @param receiver
     *     the player, still in its slot
     */
    public void leave(final ServerPlayer receiver) {
        if (this.size != 0) {
            this.giveBack(receiver);
        }
    }

    /**
     * Tells the audience where the source went since the last time
     *
     * @param slots
     *     the level's transmitters
     * @param updates
     *     the region's updates
     */
    public void tick(final WaypointSlots slots, final WaypointUpdates updates) {
        if (this.size == 0) {
            return;
        }
        if (this.viewers != updates.viewers() || !slots.holds(this.slot, this.source)) {
            this.disband();
            return;
        }

        final BlockPos block = this.source.blockPosition();
        final ChunkPos chunk = this.source.chunkPosition();
        final int taken = block.distManhattan(this.block);
        final int crossed = chunk.getChessboardDistance(this.chunk);
        final ChunkViewers there = updates.viewersOf(this.chunk);
        final ChunkViewers here = crossed == 0 ? there : updates.viewersOf(chunk);
        final boolean tellsAll = block.distManhattan(this.seenBlock) > UNTOLD_STEPS;
        final boolean seenIsLast = block.equals(this.seenBlock) || tellsAll;
        final long[] tracking = this.tracking();
        final int words = this.viewers.words();
        this.fit(words);

        final long[] told = updates.told();
        final long[] followed = updates.followed();
        final long[] anew = updates.anew();
        long anyTold = 0L;
        long anyFollowed = 0L;
        long anyAnew = 0L;
        for (int word = 0; word < words; ++word) {
            final long atBlock = this.atBlock[word];
            final long atChunk = this.atChunk[word];
            final long outOfSight = taken > 1 ? atBlock & ~(here == null ? 0L : here.holders(word)) : 0L;
            final long inSight = crossed > 1 ? atChunk : atChunk & (there == null ? 0L : there.holders(word));
            final long seeing = this.seeing[word];
            // unknown until the tracker is through with the region again
            final long tracks = tracking == null ? seeing : word < tracking.length ? tracking[word] : 0L;
            final long left = seenIsLast ? 0L : seeing & ~tracks;
            told[word] = (taken == 0 ? left : tellsAll ? atBlock : atBlock & ~seeing | left) & ~outOfSight;
            followed[word] = crossed == 0 ? 0L : atChunk & ~inSight;
            anew[word] = outOfSight | inSight;
            this.seeing[word] = (seenIsLast ? atBlock : seeing) & tracks & ~outOfSight;
            anyTold |= told[word];
            anyFollowed |= followed[word];
            anyAnew |= anew[word];
        }

        if (anyTold != 0L) {
            updates.send(WaypointReceiver.positionUpdate(this.source, block), told);
        }
        if (anyFollowed != 0L) {
            updates.send(ClientboundTrackedWaypointPacket.updateWaypointChunk(this.source.getUUID(), WaypointReceiver.icon(this.source), chunk), followed);
        }
        if (anyAnew != 0L) {
            this.showAnew(anew, block, chunk, here, updates);
        }

        this.steps = slots.steps(this.slot);
        this.block = block;
        this.chunk = chunk;
        if (seenIsLast) {
            this.seenBlock = block;
        }
    }

    private void showAnew(final long[] anew, final BlockPos block, final ChunkPos chunk, final @Nullable ChunkViewers here, final WaypointUpdates updates) {
        final long[] atBlock = updates.told();
        final long[] atChunk = updates.followed();
        long anyAtBlock = 0L;
        long anyAtChunk = 0L;
        // the audience's own words may still be as many as those of a larger region it was in
        for (int word = 0; word < anew.length; ++word) {
            long near = anew[word];
            for (long left = near; left != 0L; left &= left - 1L) {
                final int viewer = (word << 6) + Long.numberOfTrailingZeros(left);
                final ServerPlayer receiver = this.viewers.player(viewer);
                if (WaypointTransmitter.isReallyFar(this.source, receiver)) {
                    near &= ~(1L << viewer);
                    this.giveBack(receiver, viewer);
                    receiver.canvas$waypoints.look(this.slot);
                }
            }

            final long holders = here == null ? 0L : here.holders(word);
            atBlock[word] = near & holders;
            atChunk[word] = near & ~holders;
            this.atBlock[word] = this.atBlock[word] & ~near | atBlock[word];
            this.atChunk[word] = this.atChunk[word] & ~near | atChunk[word];
            anyAtBlock |= atBlock[word];
            anyAtChunk |= atChunk[word];
        }

        if (anyAtBlock != 0L) {
            updates.send(ClientboundTrackedWaypointPacket.addWaypointPosition(this.source.getUUID(), WaypointReceiver.icon(this.source), block), atBlock);
        }
        if (anyAtChunk != 0L) {
            updates.send(ClientboundTrackedWaypointPacket.addWaypointChunk(this.source.getUUID(), WaypointReceiver.icon(this.source), chunk), atChunk);
        }
    }

    private long @Nullable [] tracking() {
        final ChunkMap.TrackedEntity tracker = this.source.moonrise$getTrackedEntity();
        return tracker == null ? NOBODY : tracker.canvas$tracking(this.viewers);
    }

    private void fit(final int words) {
        if (this.atBlock.length < words) {
            this.atBlock = Arrays.copyOf(this.atBlock, words);
            this.atChunk = Arrays.copyOf(this.atChunk, words);
            this.seeing = Arrays.copyOf(this.seeing, words);
        }
    }
}
