package io.canvasmc.canvas.world.waypoints;

import ca.spottedleaf.moonrise.common.PlatformHooks;
import ca.spottedleaf.moonrise.patches.chunk_system.player.ChunkSystemServerPlayer;
import ca.spottedleaf.moonrise.patches.chunk_system.player.RegionizedPlayerChunkLoader;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.game.ClientboundTrackedWaypointPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.waypoints.Waypoint;
import net.minecraft.world.waypoints.WaypointTransmitter;
import org.jspecify.annotations.Nullable;

/**
 * What one player is shown of the {@link WaypointSlots}. Each time a transmitter is looked at, it is worked out how far it and
 * the player can move before that could change what is shown, and until they have, it is left alone.
 *
 * <p>
 * A player in the same region is left to its {@link WaypointAudience} while it is shown at its block or chunk.
 *
 * @implNote What is shown when follows {@link WaypointTransmitter.EntityBlockConnection},
 *     {@link WaypointTransmitter.EntityChunkConnection} and {@link WaypointTransmitter.EntityAzimuthConnection}, without an
 *     object for each pair.
 */
public final class WaypointReceiver {
    private static final int MAX_UPDATE_INTERVAL = 20;
    private static final int RUN = 64;
    private static final int FEW = 12; // of a run, up to which it is cheaper to go through them one by one
    private static final int LONGEST_REST = 1 << 27;
    private static final float ANGLE_STEP = 0.008726646F;
    private static final double ANGLE_ERROR = 1.0E-4; // of the arc tangent's lookup table
    private static final double DISTANCE_ERROR = 2.5E-7; // of the float a distance is compared as

    private static final byte NOTHING = 0;
    private static final byte BLOCK = 1;
    private static final byte CHUNK = 2;
    private static final byte AZIMUTH = 3;
    private static final byte FOLLOWED = 4; // at its block or chunk, by its audience

    private final ServerPlayer player;
    private final WaypointSlots slots;
    private final double scaleSqr;
    private Page[] pages = new Page[0];
    private Vec3 position;
    private double range;
    private boolean spectator;
    private int viewDistance;
    private @Nullable Entity vehicle;
    private int travelled;
    private int atChunk; // how many are shown at their chunk
    private long nextChange;

    public WaypointReceiver(final ServerPlayer player, final WaypointSlots slots, final double scale) {
        this.player = player;
        this.slots = slots;
        this.scaleSqr = scale * scale;
        this.position = player.position();
        this.range = player.waypointReceiveRangeCached;
        this.spectator = player.isSpectator();
        this.viewDistance = PlatformHooks.get().getSendViewDistance(player);
        this.nextChange = slots.nextChange();
    }

    /**
     * Whether this follows the slots
     *
     * @param slots
     *     the slots
     *
     * @return {@code true} if it does, {@code false} otherwise
     */
    public boolean follows(final WaypointSlots slots) {
        return this.slots == slots;
    }

    /**
     * Counts the player's own movement and follows what changed
     */
    public void move() {
        final double moved = this.position.distanceTo(this.player.position());
        final boolean outdated = WaypointSlots.isJump(moved) || this.range != this.player.waypointReceiveRangeCached || this.spectator != this.player.isSpectator()
            || this.viewDistance != PlatformHooks.get().getSendViewDistance(this.player) || this.vehicle != this.player.getVehicle();
        this.position = this.player.position();
        this.range = this.player.waypointReceiveRangeCached;
        this.spectator = this.player.isSpectator();
        this.viewDistance = PlatformHooks.get().getSendViewDistance(this.player);
        this.vehicle = this.player.getVehicle();
        if (outdated) {
            this.recheckAll();
        } else {
            this.travelled += WaypointSlots.units(moved);
        }

        for (Entity vehicle = this.vehicle; vehicle != null; vehicle = vehicle.getVehicle()) {
            // what carries the player isn't shown to it, whatever else that comes to ride on
            if (vehicle instanceof LivingEntity living) {
                this.recheck(living);
            }
        }
        this.followChanges();
    }

    /**
     * Brings what the player is shown of one page up to date
     *
     * @param page
     *     the page
     * @param updates
     *     what is told to more players than one
     */
    public void tick(final int page, final WaypointUpdates updates) {
        final WaypointLooks looks = updates.looks();
        looks.clear();
        this.lookAhead(page, looks);
        this.carryOut(page, looks, 0, updates);
    }

    /**
     * Works out what is to be done about one page without doing it, which any thread may as long as the region changes nothing
     *
     * @param page
     *     the page
     * @param looks
     *     where to write it down
     */
    public void lookAhead(final int page, final WaypointLooks looks) {
        if (page < this.pages.length) {
            this.lookAhead(this.pages[page], page << WaypointSlots.PAGE_BITS, this.slots.travelledIn(page), this.slots.stepsIn(page), looks);
        }
        looks.endReceiver();
    }

    private void lookAhead(final Page page, final int firstSlot, final int[] travelled, final int[] steps, final WaypointLooks looks) {
        final int[] limits = page.limits;
        final int[] known = page.steps;
        final int[] waits = page.waits;
        final int own = this.travelled;
        final int next = this.player.tickCount + 1;
        for (int run = 0; run < WaypointSlots.PAGE_SIZE; run += RUN) {
            long awake = page.awake[run / RUN];
            if (Long.bitCount(awake) > FEW) {
                int any = 0;
                for (int index = run; index < run + RUN; ++index) {
                    any |= limits[index] - own - travelled[index] | waits[index] - next | known[index] - steps[index];
                }
                if (any >= 0) {
                    continue;
                }
            }

            for (; awake != 0L; awake &= awake - 1L) {
                final int index = run + Long.numberOfTrailingZeros(awake);
                if ((limits[index] - own - travelled[index] | waits[index] - next) < 0) {
                    if (!this.lookAheadAtFar(page, index, firstSlot + index, looks)) {
                        looks.look(index);
                    }
                } else if (known[index] - steps[index] < 0) {
                    looks.follow(index);
                }
            }
        }
    }

    // comes to the same as looking at it, for one that stays shown at an angle
    private boolean lookAheadAtFar(final Page page, final int index, final int slot, final WaypointLooks looks) {
        final int travelled = this.slots.travelled(slot) + this.travelled;
        final int steps = this.slots.steps(slot) + LONGEST_REST;
        final LivingEntity source = this.slots.transmitter(slot);
        if (page.shown[index] != AZIMUTH || source == null || page.sources[index] != source) {
            return false;
        }

        final double distanceSqr = this.player.distanceToSqr(source);
        if (!(distanceSqr > WaypointTransmitter.REALLY_FAR_DISTANCE * WaypointTransmitter.REALLY_FAR_DISTANCE)) {
            return false;
        }
        final int wait = this.untilUpdate(source, distanceSqr);
        if (wait != 0) {
            looks.rest(index, travelled + unitsUntilClose(distanceSqr), steps, this.player.tickCount + wait);
            return true;
        }
        if (WaypointTransmitter.doesSourceIgnoreReceiver(source, this.player) || !WaypointTransmitter.isReallyFar(source, this.player) || this.mayHaveSentChunk(source)) {
            return false;
        }

        final int last = (int) page.where[index];
        final float angle = this.angleTo(source);
        final boolean turned = Mth.abs(angle - Float.intBitsToFloat(last)) > ANGLE_STEP;
        final double rest = this.restAtAngle(source, source.distanceTo(this.player), turned ? angle : Float.intBitsToFloat(last), angle);
        final int limit = travelled + Mth.floor(Math.min(rest * WaypointSlots.UNITS_PER_BLOCK, LONGEST_REST));
        if (turned) {
            looks.tell(index, limit, steps, Float.floatToRawIntBits(angle), ClientboundTrackedWaypointPacket.updateWaypointAzimuth(source.getUUID(), this.slots.icon(slot, source), angle));
        } else {
            looks.rest(index, limit, steps, Page.NO_WAIT);
        }
        return true;
    }

    /**
     * Does what was worked out
     *
     * @param page
     *     the page
     * @param looks
     *     what is to be done, since which nothing the player is shown of the page has changed
     * @param receiver
     *     which of the receivers in it this is
     * @param updates
     *     what is told to more players than one
     */
    public void carryOut(final int page, final WaypointLooks looks, final int receiver, final WaypointUpdates updates) {
        for (int look = looks.start(receiver), end = looks.end(receiver); look < end; ++look) {
            final Page shown = this.pages[page];
            final int index = looks.index(look);
            switch (looks.kind(look)) {
                case WaypointLooks.LOOK -> this.look((page << WaypointSlots.PAGE_BITS) + index, false, false);
                case WaypointLooks.FOLLOW -> this.follow(page, index, updates);
                case WaypointLooks.TELL -> {
                    this.player.connection.send(looks.takePacket(look));
                    shown.where[index] = looks.angle(look);
                    shown.rest(index, looks.limit(look), looks.steps(look), Page.NO_WAIT);
                }
                default -> shown.rest(index, looks.limit(look), looks.steps(look), looks.tick(look));
            }
        }
    }

    // it came to another block or may have left its chunk, which is all that can have changed
    private void follow(final int page, final int index, final WaypointUpdates updates) {
        final Page shown = this.pages[page];
        final int slot = (page << WaypointSlots.PAGE_BITS) + index;
        if (shown.shown[index] == BLOCK && updates.tell(slot, shown.sources[index], shown.steps[index], this.player)) {
            shown.steps[index] = updates.steps(slot);
        } else {
            this.look(slot, false, false);
        }
    }

    private void followChanges() {
        final int known = this.pages.length;
        final int pages = this.slots.pages();
        if (known < pages) {
            this.pages = Arrays.copyOf(this.pages, pages);
            for (int page = known; page < pages; ++page) {
                this.pages[page] = new Page();
            }
            for (int slot = known << WaypointSlots.PAGE_BITS; slot < pages << WaypointSlots.PAGE_BITS; ++slot) {
                this.recheck(slot);
            }
        }

        while (true) {
            final int change = this.slots.change(this.nextChange);
            if (change == -1) {
                return;
            }
            if (change == -2) {
                this.nextChange = this.slots.nextChange();
                this.showAllAnew();
                return;
            }
            if (change >>> 1 >= this.pages.length << WaypointSlots.PAGE_BITS) {
                // in a page that was added since, which starts with everything to be looked at
                this.followChanges();
                return;
            }

            ++this.nextChange;
            this.look(change >>> 1, (change & 1) != 0, true);
        }
    }

    private void showAllAnew() {
        final int slots = this.pages.length << WaypointSlots.PAGE_BITS;
        for (int slot = 0; slot < slots; ++slot) {
            final Page page = this.pages[slot >>> WaypointSlots.PAGE_BITS];
            final int index = slot & WaypointSlots.PAGE_SIZE - 1;
            if (page.shown[index] != NOTHING && page.sources[index] != this.slots.transmitter(slot)) {
                // first, as another may have the same id
                this.hide(page, index);
            }
        }
        for (int slot = 0; slot < slots; ++slot) {
            this.look(slot, true, true);
        }
    }

    private void recheckAll() {
        for (int slot = 0, end = this.pages.length << WaypointSlots.PAGE_BITS; slot < end; ++slot) {
            this.leaveAudience(this.pages[slot >>> WaypointSlots.PAGE_BITS], slot & WaypointSlots.PAGE_SIZE - 1);
            this.recheck(slot);
        }
    }

    /**
     * Has the transmitters looked at again that are shown at a chunk the player was sent
     *
     * @param chunk
     *     the chunk's key
     */
    public void chunkSent(final long chunk) {
        if (this.atChunk == 0) {
            return;
        }

        for (int page = 0; page < this.pages.length; ++page) {
            final long[] where = this.pages[page].where;
            for (int index = 0; index < WaypointSlots.PAGE_SIZE; ++index) {
                if (where[index] == chunk && this.pages[page].shown[index] == CHUNK) {
                    this.recheck((page << WaypointSlots.PAGE_BITS) + index);
                }
            }
        }
    }

    private void recheck(final int slot) {
        final Page page = this.pages[slot >>> WaypointSlots.PAGE_BITS];
        final int index = slot & WaypointSlots.PAGE_SIZE - 1;
        page.limits[index] = this.slots.travelled(slot) + this.travelled - 1;
        page.awake[index / RUN] |= 1L << index;
    }

    private void leaveAudience(final Page page, final int index) {
        if (page.shown[index] == FOLLOWED) {
            ((ServerPlayer) page.sources[index]).canvas$waypointAudience.giveBack(this.player);
        }
    }

    /**
     * Has the player look after what it is shown of the transmitter by itself, after its audience did
     *
     * @param slot
     *     the transmitter's slot
     * @param source
     *     the transmitter
     * @param atBlock
     *     whether it is shown at its block, not its chunk
     * @param steps
     *     the {@link WaypointSlots#steps(int) steps} up to the block it is shown at
     * @param chunk
     *     the chunk it is shown at
     */
    void takeBack(final int slot, final LivingEntity source, final boolean atBlock, final int steps, final long chunk) {
        final Page page = this.pages[slot >>> WaypointSlots.PAGE_BITS];
        final int index = slot & WaypointSlots.PAGE_SIZE - 1;
        page.sources[index] = source;
        page.steps[index] = steps;
        page.where[index] = chunk;
        this.shown(page, index, atBlock ? BLOCK : CHUNK);
        this.recheck(slot);
    }

    private void shown(final Page page, final int index, final byte shown) {
        this.atChunk += (shown == CHUNK ? 1 : 0) - (page.shown[index] == CHUNK ? 1 : 0);
        page.shown[index] = shown;
    }

    /**
     * Has the transmitter looked at again
     *
     * @param transmitter
     *     the transmitter
     */
    public void recheck(final LivingEntity transmitter) {
        final int slot = transmitter.canvas$waypointSlot;
        if (slot >>> WaypointSlots.PAGE_BITS < this.pages.length && this.slots.holds(slot, transmitter)) {
            this.recheck(slot);
        }
    }

    /**
     * Hides everything that is shown
     */
    public void hideAll() {
        for (final Page page : this.pages) {
            for (int index = 0; index < WaypointSlots.PAGE_SIZE; ++index) {
                this.leaveAudience(page, index);
                if (page.shown[index] != NOTHING) {
                    this.hide(page, index);
                }
            }
        }
    }

    /**
     * Has what the player is shown of the transmitter brought up to date now
     *
     * @param slot
     *     the transmitter's slot
     */
    void look(final int slot) {
        this.look(slot, false, true);
    }

    private void look(final int slot, final boolean anew, final boolean now) {
        final Page page = this.pages[slot >>> WaypointSlots.PAGE_BITS];
        final int index = slot & WaypointSlots.PAGE_SIZE - 1;
        this.leaveAudience(page, index);
        page.wait(index, Page.NO_WAIT);
        final int travelled = this.slots.travelled(slot) + this.travelled;
        final int steps = this.slots.steps(slot);
        final LivingEntity source = this.slots.transmitter(slot);
        if (page.shown[index] != NOTHING && page.sources[index] != source) {
            this.hide(page, index);
        }
        if (source == null || source == this.player) {
            page.sleep(index, travelled, steps);
            return;
        }

        if (!now) {
            final double distanceSqr = this.player.distanceToSqr(source);
            if (distanceSqr > WaypointTransmitter.REALLY_FAR_DISTANCE * WaypointTransmitter.REALLY_FAR_DISTANCE) {
                final int wait = this.untilUpdate(source, distanceSqr);
                if (wait != 0) {
                    if (page.shown[index] != BLOCK) {
                        page.rest(index, travelled + unitsUntilClose(distanceSqr), steps + LONGEST_REST, this.player.tickCount + wait);
                    }
                    return;
                }
            }
        }

        final boolean ignored = WaypointTransmitter.doesSourceIgnoreReceiver(source, this.player);
        if (anew || page.shown[index] == NOTHING || !this.update(page, index, slot, source, ignored, steps)) {
            this.show(page, index, source, ignored);
        }
        if (ignored && this.isHidden(source)) {
            page.sleep(index, travelled, steps);
            return;
        }
        if (this.joinAudience(page, index, slot, source, steps)) {
            this.shown(page, index, FOLLOWED);
            page.sleep(index, travelled, steps);
            return;
        }

        final double rest = Math.min(this.rest(page, index, source, ignored) * WaypointSlots.UNITS_PER_BLOCK, LONGEST_REST);
        page.limits[index] = travelled + Mth.floor(rest);
        page.steps[index] = steps + switch (page.shown[index]) {
            case BLOCK -> 0;
            case CHUNK -> stepsWithin(page.where[index], source.blockPosition());
            default -> LONGEST_REST;
        };
        page.awake[index / RUN] |= 1L << index;
    }

    // the ticks until one far away is told of again
    private int untilUpdate(final LivingEntity source, final double distanceSqr) {
        final int interval = (int) Math.min(MAX_UPDATE_INTERVAL, 1.0 + distanceSqr / this.scaleSqr);
        final int since = (this.player.tickCount + source.getId()) % interval;
        return since == 0 ? 0 : interval - since;
    }

    // how far the two can move before it may have to be shown otherwise, whatever tick that is in
    private static int unitsUntilClose(final double distanceSqr) {
        return Mth.floor(Math.min((Math.sqrt(distanceSqr) - WaypointTransmitter.REALLY_FAR_DISTANCE) * WaypointSlots.UNITS_PER_BLOCK, LONGEST_REST));
    }

    // wherever the two go, until a change is written for the source or the player rechecks it
    private boolean isHidden(final LivingEntity source) {
        return !this.spectator && source.isSpectator() || !this.player.getBukkitEntity().canSeeNMS(source);
    }

    // the audience knows nothing of what only concerns this player and the source, so that must not be able to matter
    private boolean joinAudience(final Page page, final int index, final int slot, final LivingEntity source, final int steps) {
        if (page.shown[index] != BLOCK && page.shown[index] != CHUNK) {
            return false;
        }
        if (this.spectator || this.vehicle != null || !(this.range >= WaypointAudience.UNLIMITED)) {
            return false;
        }
        if (!(source instanceof ServerPlayer other) || other.canvas$viewerSlots != this.player.canvas$viewerSlots || other.isSpectator()
            || !(other.waypointTransmitRangeCached >= WaypointAudience.UNLIMITED)) {
            return false;
        }

        if (other.canvas$waypointAudience == null) {
            other.canvas$waypointAudience = new WaypointAudience(other);
        }
        return other.canvas$waypointAudience.add(this.player, slot, steps, page.shown[index] == BLOCK);
    }

    /**
     * Updates what is shown of the source
     *
     * @return {@code true} if it still shows the source the right way, {@code false} otherwise
     */
    private boolean update(final Page page, final int index, final int slot, final LivingEntity source, final boolean ignored, final int steps) {
        if (ignored) {
            return false;
        }

        final long last = page.where[index];
        switch (page.shown[index]) {
            case BLOCK -> {
                if (steps - page.steps[index] > 1) {
                    return false;
                }
                if (steps != page.steps[index]) {
                    this.player.connection.send(positionUpdate(source, source.blockPosition()));
                }
                return true;
            }
            case CHUNK -> {
                final ChunkPos position = source.chunkPosition();
                final int distance = position.getChessboardDistance(ChunkPos.getX(last), ChunkPos.getZ(last));
                if (distance > 1 || WaypointTransmitter.isChunkVisible(ChunkPos.unpack(last), this.player)) {
                    return false;
                }
                if (distance > 0) {
                    this.player.connection.send(ClientboundTrackedWaypointPacket.updateWaypointChunk(source.getUUID(), this.slots.icon(slot, source), position));
                    page.where[index] = position.pack();
                }
                return true;
            }
            default -> {
                if (!WaypointTransmitter.isReallyFar(source, this.player) || this.isChunkVisible(source)) {
                    return false;
                }

                final float angle = this.angleTo(source);
                if (Mth.abs(angle - Float.intBitsToFloat((int) last)) > ANGLE_STEP) {
                    this.player.connection.send(ClientboundTrackedWaypointPacket.updateWaypointAzimuth(source.getUUID(), this.slots.icon(slot, source), angle));
                    page.where[index] = Float.floatToRawIntBits(angle);
                }
                return true;
            }
        }
    }

    private void show(final Page page, final int index, final LivingEntity source, final boolean ignored) {
        if (ignored || !source.canvas$hasTicked()) {
            if (page.shown[index] != NOTHING) {
                this.hide(page, index);
            }
            return;
        }

        final ClientboundTrackedWaypointPacket packet;
        if (WaypointTransmitter.isReallyFar(source, this.player)) {
            final float angle = this.angleTo(source);
            packet = ClientboundTrackedWaypointPacket.addWaypointAzimuth(source.getUUID(), icon(source), angle);
            this.shown(page, index, AZIMUTH);
            page.where[index] = Float.floatToRawIntBits(angle);
        } else if (!this.isChunkVisible(source)) {
            final ChunkPos position = source.chunkPosition();
            packet = ClientboundTrackedWaypointPacket.addWaypointChunk(source.getUUID(), icon(source), position);
            this.shown(page, index, CHUNK);
            page.where[index] = position.pack();
        } else {
            packet = ClientboundTrackedWaypointPacket.addWaypointPosition(source.getUUID(), icon(source), source.blockPosition());
            this.shown(page, index, BLOCK);
        }

        page.sources[index] = source;
        this.player.connection.send(packet);
    }

    // only looked up if the chunk is close enough
    private boolean isChunkVisible(final LivingEntity source) {
        return this.mayHaveSentChunk(source) && WaypointTransmitter.isChunkVisible(source.chunkPosition(), this.player);
    }

    private boolean mayHaveSentChunk(final LivingEntity source) {
        final RegionizedPlayerChunkLoader.PlayerChunkLoaderData loader = ((ChunkSystemServerPlayer) this.player).moonrise$getChunkLoader();
        return loader != null && loader.canvas$mayHaveSent(Mth.floor(source.getX()) >> 4, Mth.floor(source.getZ()) >> 4);
    }

    private void hide(final Page page, final int index) {
        this.player.connection.send(ClientboundTrackedWaypointPacket.removeWaypoint(page.sources[index].getUUID()));
        this.shown(page, index, NOTHING);
        page.sources[index] = null;
    }

    static ClientboundTrackedWaypointPacket positionUpdate(final LivingEntity source, final BlockPos position) {
        return ClientboundTrackedWaypointPacket.updateWaypointPosition(source.getUUID(), icon(source), position);
    }

    static Waypoint.Icon icon(final LivingEntity source) {
        return source.waypointIcon().cloneAndAssignStyle(source);
    }

    private float angleTo(final LivingEntity source) {
        return (float) Mth.atan2(this.player.getX() - source.getX(), -(this.player.getZ() - source.getZ()));
    }

    /**
     * Gets how many blocks the source and the player can move, both counted, before the source has to be looked at again
     */
    private double rest(final Page page, final int index, final LivingEntity source, final boolean ignored) {
        final double distance = source.distanceTo(this.player);
        final double minRange = Math.min(source.waypointTransmitRangeCached, this.range);
        final byte shown = page.shown[index];
        if (shown == NOTHING) {
            if (!ignored) {
                return -1.0; // it hasn't ticked
            }
            return Math.max(0.0, distance - minRange - distance * DISTANCE_ERROR);
        }
        final double inRange = this.spectator ? Double.MAX_VALUE : minRange - distance - distance * DISTANCE_ERROR;
        if (shown == BLOCK) {
            final double near = WaypointTransmitter.REALLY_FAR_DISTANCE - distance - distance * DISTANCE_ERROR;
            return near <= 0.0 ? -1.0 : Math.max(0.0, Math.min(inRange, near));
        }

        if (shown == CHUNK) {
            // from the next tick on it is shown at its block if the player sees that
            return WaypointTransmitter.isChunkVisible(ChunkPos.unpack(page.where[index]), this.player) ? -1.0 : Math.max(0.0, inRange);
        }
        return this.restAtAngle(source, distance, Float.intBitsToFloat((int) page.where[index]), this.angleTo(source));
    }

    // the same for one that is shown at an angle, now at the other one
    private double restAtAngle(final LivingEntity source, final double distance, final float shown, final float angle) {
        final int chunks = source.chunkPosition().getChessboardDistance(this.player.chunkPosition());
        if (chunks <= this.viewDistance + 1) {
            return -1.0; // the player may be sent the chunk any time
        }

        // the angle also jumps where it goes from half a turn to minus half a turn
        final double turn = Math.min(ANGLE_STEP - Mth.abs(angle - shown), Math.PI - Mth.abs(angle)) - ANGLE_ERROR;
        double rest = this.spectator ? Double.MAX_VALUE : Math.min(source.waypointTransmitRangeCached, this.range) - distance - distance * DISTANCE_ERROR;
        rest = Math.min(rest, SectionPos.sectionToBlockCoord(chunks - this.viewDistance - 2));
        rest = Math.min(rest, distance - WaypointTransmitter.REALLY_FAR_DISTANCE - distance * DISTANCE_ERROR);
        rest = Math.min(rest, Math.sqrt(source.distanceToSqr(this.player.getX(), source.getY(), this.player.getZ())) * Math.sin(turn));
        return Math.max(0.0, rest);
    }

    /**
     * Gets how many blocks can be walked from the position without leaving the chunk
     */
    private static int stepsWithin(final long chunk, final BlockPos position) {
        final int x = position.getX() - SectionPos.sectionToBlockCoord(ChunkPos.getX(chunk));
        final int z = position.getZ() - SectionPos.sectionToBlockCoord(ChunkPos.getZ(chunk));
        return Math.max(0, Math.min(Math.min(x, 15 - x), Math.min(z, 15 - z)));
    }

    private static final class Page {
        private static final int NO_WAIT = Integer.MAX_VALUE;
        private static final int[] NO_WAITS = new int[WaypointSlots.PAGE_SIZE];

        static {
            Arrays.fill(NO_WAITS, NO_WAIT);
        }

        private final int[] limits = new int[WaypointSlots.PAGE_SIZE]; // of the source's and the player's movement, added up
        private final int[] steps = new int[WaypointSlots.PAGE_SIZE]; // of the source, up to where what is shown stays right
        private final byte[] shown = new byte[WaypointSlots.PAGE_SIZE];
        private final long[] where = new long[WaypointSlots.PAGE_SIZE]; // the chunk or angle last sent
        private final @Nullable LivingEntity[] sources = new LivingEntity[WaypointSlots.PAGE_SIZE];
        private final long[] awake = new long[WaypointSlots.PAGE_SIZE / RUN]; // which have to be looked at again some time
        private int[] waits = NO_WAITS; // the tick from which those far away are told again, everyone's until one of them is

        private void rest(final int index, final int limit, final int steps, final int tick) {
            this.limits[index] = limit;
            this.steps[index] = steps;
            this.wait(index, tick);
        }

        private void wait(final int index, final int tick) {
            if (this.waits == NO_WAITS) {
                if (tick == NO_WAIT) {
                    return;
                }
                this.waits = NO_WAITS.clone();
            }
            this.waits[index] = tick;
        }

        private void sleep(final int index, final int travelled, final int steps) {
            this.limits[index] = travelled + LONGEST_REST;
            this.steps[index] = steps + LONGEST_REST;
            this.awake[index / RUN] &= ~(1L << index);
        }
    }
}
