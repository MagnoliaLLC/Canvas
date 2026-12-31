package io.canvasmc.canvas.world.entities;

import java.util.Arrays;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that a player finds exactly those entities the ones before it left, in the chunk they left them in.
 */
@Normal
public class InactiveEntitiesTest {
    private static final AABB NEAR = new AABB(4.0, 0.0, 4.0, 5.0, 2.0, 5.0);
    private static final AABB FAR = new AABB(400.0, 0.0, 4.0, 401.0, 2.0, 5.0);

    private final InactiveEntities inactive = new InactiveEntities();
    private final Entity[] entities = new Entity[40];

    @BeforeEach
    public void make() {
        Arrays.setAll(this.entities, _ -> Mockito.mock(Entity.class));
    }

    private void leave(final int chunkX, final int chunkZ, final Entity... entities) {
        final Entity[] room = this.inactive.room(chunkX, chunkZ, entities.length);
        System.arraycopy(entities, 0, room, 0, entities.length);
        this.inactive.leave(chunkX, chunkZ, entities.length, 0.0, 0.0, 16.0, 16.0);
    }

    private Entity[] left(final int chunkX, final int chunkZ) {
        final Entity[] left = this.inactive.left(chunkX, chunkZ);
        assertNotNull(left);
        final int count = this.inactive.count(chunkX, chunkZ);
        for (int index = count; index < left.length; ++index) {
            assertNull(left[index], "kept one that is no longer left");
        }
        return Arrays.copyOf(left, count);
    }

    @Test
    public void nobodyLookedAtFirst() {
        assertNull(this.inactive.left(0, 0));
        assertFalse(this.inactive.noneInRange(0, 0, NEAR));
    }

    @Test
    public void findsWhatWasLeft() {
        this.leave(0, 0, this.entities);
        assertArrayEquals(this.entities, this.left(0, 0));
        assertFalse(this.inactive.noneInRange(0, 0, NEAR));
        assertTrue(this.inactive.noneInRange(0, 0, FAR));
        assertNull(this.inactive.left(1, 0));
    }

    @Test
    public void fewerAreLeftEachTime() {
        this.leave(3, -2, this.entities);
        final Entity[] fewer = Arrays.copyOfRange(this.entities, 10, 25);
        this.leave(3, -2, fewer);
        assertArrayEquals(fewer, this.left(3, -2));
    }

    @Test
    public void theLastOfTwoKeepsTheirPlace() {
        this.leave(1, 1, this.entities);
        this.leave(1 + 32, 1, this.entities[7]);
        assertNull(this.inactive.left(1, 1));
        assertArrayEquals(new Entity[] {this.entities[7]}, this.left(1 + 32, 1));
    }

    @Test
    public void nobodyIsInRangeOfNone() {
        this.inactive.leaveNone(5, 5);
        assertTrue(this.inactive.noneInRange(5, 5, NEAR));
    }

    @Test
    public void clearingForgetsThemAll() {
        this.leave(0, 0, this.entities);
        final Entity[] left = this.inactive.left(0, 0);
        this.inactive.clear();
        assertNull(this.inactive.left(0, 0));
        assertNotNull(left);
        assertArrayEquals(new Entity[left.length], left);
        this.leave(0, 0, this.entities[1]);
        assertArrayEquals(new Entity[] {this.entities[1]}, this.left(0, 0));
    }
}
