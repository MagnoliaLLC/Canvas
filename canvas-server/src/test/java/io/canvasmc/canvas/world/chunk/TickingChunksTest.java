package io.canvasmc.canvas.world.chunk;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that chunks get the ticks they would have had if each was looked at in every one.
 */
@Normal
public class TickingChunksTest {
    private static final int SECTIONS = 2;
    private static final int BLOCKS = 4096;

    private static final class Chunk {
        final RandomTickSchedule schedule = new RandomTickSchedule(SECTIONS);
        final long position;
        int ticking;
        int landed;
        int precipitations;
        int looks;
        int compared;

        Chunk(final long position, final int ticking) {
            this.position = position;
            this.tickWith(ticking);
        }

        void tickWith(final int ticking) {
            this.ticking = ticking;
            this.schedule.count(1, ticking);
        }

        void tick(final int tickSpeed, final RandomSource random) {
            ++this.looks;
            this.compared += this.schedule.comparesSections() ? 1 : 0;
            if (this.schedule.idle(tickSpeed)) {
                return;
            }
            this.precipitations += this.schedule.begin(tickSpeed, random);
            for (int landing = this.schedule.nextLanding(random); landing >= 0; landing = this.schedule.nextLanding(random)) {
                assertEquals(1, RandomTickSchedule.section(landing));
                assertTrue(RandomTickSchedule.index(landing) < this.ticking);
                ++this.landed;
            }
        }
    }

    private final RandomSource random = RandomSource.create(1L);

    private static void add(final TickingChunks<Chunk> chunks, final Chunk chunk) {
        chunks.add(chunk, chunk.schedule, chunk.position);
    }

    private void tick(final TickingChunks<Chunk> chunks, final int tickSpeed, final int ticks) {
        for (int i = 0; i < ticks; ++i) {
            chunks.tick(tickSpeed, chunk -> chunk.tick(tickSpeed, this.random));
        }
    }

    private static void assertNear(final double expected, final double actual) {
        assertEquals(expected, actual, 5.0 * Math.sqrt(expected) + 1.0);
    }

    @Test
    public void landsAsOftenAsWithEveryPickDrawn() {
        final TickingChunks<Chunk> chunks = new TickingChunks<>();
        final List<Chunk> all = new ArrayList<>();
        for (int i = 0; i < 64; ++i) {
            all.add(new Chunk(i, 256));
        }
        all.forEach(chunk -> add(chunks, chunk));
        this.tick(chunks, 3, 4000);

        assertNear(64 * 4000 * 3 * 256.0 / BLOCKS, all.stream().mapToInt(chunk -> chunk.landed).sum());
        assertNear(64 * 4000 * 3 / 48.0, all.stream().mapToInt(chunk -> chunk.precipitations).sum());
        assertTrue(all.stream().mapToInt(chunk -> chunk.looks).sum() < 64 * 4000 / 2);
    }

    @Test
    public void looksAtAChunkAgainWithinAFewTicks() {
        final TickingChunks<Chunk> chunks = new TickingChunks<>();
        final Chunk chunk = new Chunk(0L, 0);
        add(chunks, chunk);
        this.tick(chunks, 0, 8); // at most this long until its first turn
        chunk.looks = 0;
        this.tick(chunks, 0, 80);
        assertEquals(10, chunk.looks);
    }

    @Test
    public void comparesTheSectionsOfABusyChunkAsOftenAsThoseOfAnIdleOne() {
        final TickingChunks<Chunk> chunks = new TickingChunks<>();
        final Chunk chunk = new Chunk(0L, BLOCKS);
        add(chunks, chunk);
        this.tick(chunks, 3, 8);
        chunk.looks = 0;
        chunk.compared = 0;
        this.tick(chunks, 3, 80);
        assertEquals(80, chunk.looks);
        assertEquals(10, chunk.compared);
    }

    @Test
    public void ticksAChunkAsSoonAsItsBlocksChange() {
        final TickingChunks<Chunk> chunks = new TickingChunks<>();
        final Chunk chunk = new Chunk(0L, 0);
        add(chunks, chunk);
        for (int i = 0; i < 200; ++i) {
            this.tick(chunks, 3, 3);
            chunk.tickWith(BLOCKS);
            final int landed = chunk.landed;
            this.tick(chunks, 3, 1);
            assertEquals(landed + 3, chunk.landed);
            chunk.tickWith(0);
        }
    }

    @Test
    public void followsTheTickSpeed() {
        final TickingChunks<Chunk> chunks = new TickingChunks<>();
        final List<Chunk> all = new ArrayList<>();
        for (int i = 0; i < 64; ++i) {
            all.add(new Chunk(i, 64));
            add(chunks, all.get(i));
        }
        int picks = 0;
        for (int i = 0; i < 2000; ++i) {
            final int tickSpeed = i % 7 == 0 ? 0 : i % 5;
            this.tick(chunks, tickSpeed, 3);
            picks += tickSpeed * 3;
        }
        assertNear(64.0 * picks * 64.0 / BLOCKS, all.stream().mapToInt(chunk -> chunk.landed).sum());
        assertNear(64.0 * picks / 48.0, all.stream().mapToInt(chunk -> chunk.precipitations).sum());
    }

    @RepeatedTest(4)
    public void countsEachTickNearAPlayerWhereverAChunkGoes(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        final List<TickingChunks<Chunk>> regions = List.of(new TickingChunks<>(), new TickingChunks<>(), new TickingChunks<>());
        final Map<Chunk, TickingChunks<Chunk>> where = new HashMap<>();
        final Map<Chunk, Integer> inhabited = new HashMap<>();
        final List<Chunk> all = new ArrayList<>();
        for (int i = 0; i < 200; ++i) {
            all.add(new Chunk(ChunkPos.pack(random.nextInt(-20, 20), random.nextInt(-20, 20)), random.nextInt(3) * 100));
        }

        final NatureSpawnChunkMap near = new NatureSpawnChunkMap();
        for (int round = 0; round < 500; ++round) {
            final Chunk moved = all.get(random.nextInt(all.size()));
            final TickingChunks<Chunk> to = regions.get(random.nextInt(regions.size()));
            if (random.nextBoolean()) {
                add(to, moved);
                where.put(moved, to);
            } else {
                to.remove(moved.schedule);
                where.remove(moved, to);
            }

            final TickingChunks<Chunk> ticked = regions.get(random.nextInt(regions.size()));
            near.clear();
            near.add(random.nextInt(9), ChunkPos.pack(random.nextInt(-20, 20), random.nextInt(-20, 20)));
            near.build();
            final List<Chunk> collected = new ArrayList<>();
            ticked.collect(near, collected);
            ticked.inhabit(near);
            collected.forEach(chunk -> inhabited.merge(chunk, 1, Integer::sum));
            assertEquals(all.stream().filter(chunk -> where.get(chunk) == ticked && near.contains(chunk.position)).count(), collected.size());
            this.tick(ticked, 3, 1);

            for (final TickingChunks<Chunk> region : regions) {
                assertEquals(where.values().stream().filter(value -> value == region).count(), region.size());
            }
            for (final Chunk chunk : all) {
                assertEquals(inhabited.getOrDefault(chunk, 0).longValue(), chunk.schedule.inhabitedTicks());
            }
        }
    }
}
