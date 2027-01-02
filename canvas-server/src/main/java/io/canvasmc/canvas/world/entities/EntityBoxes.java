package io.canvasmc.canvas.world.entities;

import java.util.Arrays;
import java.util.function.Predicate;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * The bounding boxes of the entities in a chunk next to each other, so a search only reads the entities it hits, and
 * the columns of the chunk each of them touches, so it only reads the boxes near it. Where they are, what they are and if
 * they live is kept the same way, so who is around is told without reading anyone.
 */
public final class EntityBoxes {

    /** It is alive */
    public static final byte ALIVE = 0;
    /** It is not */
    public static final byte DEAD = 1;
    /** Only the entity itself tells */
    public static final byte UNTOLD = 2;

    private static final int SIDES = 6;
    private static final int AXES = 3;
    private static final int FEWEST = 4;
    private static final int LAST_BLOCK = 15;
    private static final int COLUMN_SHIFT = 1;
    private static final long FIRST_OF_EACH_ROW = 0x0101010101010101L;
    // with fewer places than this all of them are read as fast
    private static final int FEWEST_INDEXED = 24;
    private static final int MOST_SEARCHED_COLUMNS = 12;
    private static final int BLOCK_SHIFT = 6;
    private static final int PLACE_BITS = 20;
    private static final int SECTION_SHIFT = 54;
    private static final long[] NOBODY = new long[0];
    // each side of a box is rounded down to one of 512 steps, with a spare bit above it that a smaller one borrows
    private static final int STEP_BITS = 10;
    private static final int LAST_STEP = 511;
    private static final int STEPS_IN_BLOCK = 32;
    private static final int COLUMN_STEP_SHIFT = 6;
    private static final int LOWEST_STEP = -128;
    private static final long SPARE = 0x0802008020080200L;

    private final CrowdedCells cells;
    private final int minX;
    private final int minZ;
    private double[] sides = new double[FEWEST * SIDES];
    private long[] steps = new long[FEWEST]; // all six sides of each, rounded, so most who don't touch are told apart at once
    private long[] columns = new long[FEWEST];
    private double[] positions = new double[FEWEST * AXES];
    private short[] kindAt = new short[FEWEST]; // in the kinds below
    private byte[] lives = new byte[FEWEST];
    private @Nullable Entity[] entities = new Entity[FEWEST];
    private long[] orders = new long[FEWEST]; // the section of each, then how many were added before it, then its place
    private long added;
    private long @Nullable [] touching; // who touches each column, a long for each column and 64 places, null while there are few
    private long[] found = new long[FEWEST];
    private @Nullable EntityKind[] kinds = new EntityKind[1];
    private int[] kindCounts = new int[1];
    private int kindsUsed;
    private int[] unused = new int[FEWEST]; // places given back, the last one is taken first
    private int unusedCount;
    private int places;

    /**
     * Creates the boxes of a chunk
     *
     * @param cells
     *     where the entities of the chunk's world are counted
     * @param chunkX
     *     where the chunk is
     * @param chunkZ
     *     where the chunk is
     */
    public EntityBoxes(final CrowdedCells cells, final int chunkX, final int chunkZ) {
        this.cells = cells;
        this.minX = chunkX << 4;
        this.minZ = chunkZ << 4;
    }

    public CrowdedCells cells() {
        return this.cells;
    }

    /**
     * Takes a place for an entity
     *
     * @param entity
     *     the entity
     * @param section
     *     which section of the chunk it is in, counted from the lowest
     * @param box
     *     its box
     * @param position
     *     where it is
     * @param kind
     *     what it is
     * @param life
     *     if it is alive, one of the constants here
     *
     * @return the place
     */
    public int add(final Entity entity, final int section, final AABB box, final Vec3 position, final EntityKind kind, final byte life) {
        final int place = this.unusedCount == 0 ? this.places++ : this.unused[--this.unusedCount];
        if (place == this.columns.length) {
            this.sides = Arrays.copyOf(this.sides, this.sides.length << 1);
            this.columns = Arrays.copyOf(this.columns, this.columns.length << 1);
            this.steps = Arrays.copyOf(this.steps, this.steps.length << 1);
            this.positions = Arrays.copyOf(this.positions, this.positions.length << 1);
            this.kindAt = Arrays.copyOf(this.kindAt, this.kindAt.length << 1);
            this.lives = Arrays.copyOf(this.lives, this.lives.length << 1);
            this.entities = Arrays.copyOf(this.entities, this.entities.length << 1);
            this.orders = Arrays.copyOf(this.orders, this.orders.length << 1);
        }
        this.entities[place] = entity;
        this.orders[place] = (long) section << SECTION_SHIFT | this.added++ << PLACE_BITS | place;
        this.columns[place] = 0L;
        if (this.touching != null ? place >> BLOCK_SHIFT << BLOCK_SHIFT >= this.touching.length : place == FEWEST_INDEXED) {
            this.index();
        }
        this.set(place, box);
        this.move(place, position.x, position.y, position.z);
        this.kindAt[place] = (short) this.count(kind);
        this.lives[place] = life;
        return place;
    }

    private void index() {
        final int blocks = (this.columns.length - 1 >> BLOCK_SHIFT) + 1;
        if (this.touching != null) {
            this.touching = Arrays.copyOf(this.touching, blocks << BLOCK_SHIFT);
            return;
        }

        this.touching = new long[blocks << BLOCK_SHIFT];
        for (int place = 0; place < this.places; ++place) {
            this.touch(this.touching, place, this.columns[place]);
        }
    }

    private void touch(final long[] touching, final int place, final long changedColumns) {
        final int block = place >> BLOCK_SHIFT << BLOCK_SHIFT;
        for (long left = changedColumns; left != 0L; left &= left - 1L) {
            touching[block | Long.numberOfTrailingZeros(left)] ^= 1L << place;
        }
    }

    /**
     * Gets if it is worth it to {@link #find(AABB, long, int, int)} a box, rather than to ask about everyone
     *
     * @param columns
     *     what {@link #columnsOf(AABB)} gives for the box
     *
     * @return {@code true} if it is
     */
    public boolean isIndexed(final long columns) {
        return this.touching != null && Long.bitCount(columns) <= MOST_SEARCHED_COLUMNS;
    }

    /**
     * Finds everyone whose box intersects another one
     *
     * @param box
     *     the other box
     * @param columns
     *     what {@link #columnsOf(AABB)} gives for it
     * @param minSection
     *     the lowest section to look in, counted from the lowest of the chunk
     * @param maxSection
     *     the highest section to look in
     *
     * @return one for each that {@link #get(long)} takes, section by section and in the order they were added to it
     */
    public long[] find(final AABB box, final long columns, final int minSection, final int maxSection) {
        final long[] touching = this.touching;
        final long[] steps = this.steps;
        final long wanted = this.stepsAcross(box);
        int count = 0;
        for (int block = 0; block < this.places; block += 1 << BLOCK_SHIFT) {
            long candidates = 0L;
            for (long left = columns; left != 0L; left &= left - 1L) {
                candidates |= touching[block | Long.numberOfTrailingZeros(left)];
            }

            for (; candidates != 0L; candidates &= candidates - 1L) {
                final int place = block | Long.numberOfTrailingZeros(candidates);
                if ((steps[place] - wanted & SPARE) != SPARE || !this.intersects(place, box)) {
                    continue;
                }

                final long order = this.orders[place];
                final int section = (int) (order >>> SECTION_SHIFT);
                if (section >= minSection && section <= maxSection) {
                    if (count == this.found.length) {
                        this.found = Arrays.copyOf(this.found, count << 1);
                    }
                    this.found[count++] = order;
                }
            }
        }
        if (count == 0) {
            return NOBODY;
        }

        final long[] found = Arrays.copyOf(this.found, count);
        if (count > 1) {
            Arrays.sort(found);
        }
        return found;
    }

    /**
     * Finds the first few of those {@link #find(AABB, long, int, int)} gives, which are read with {@link #first(int)} until somebody
     * looks for others
     *
     * @param box
     *     the other box
     * @param columns
     *     what {@link #columnsOf(AABB)} gives for it
     * @param minSection
     *     the lowest section to look in, counted from the lowest of the chunk
     * @param maxSection
     *     the highest section to look in
     * @param limit
     *     how many are wanted
     *
     * @return how many there are, or one more than were wanted if there may be more
     */
    public int findFirst(final AABB box, final long columns, final int minSection, final int maxSection, final int limit) {
        if (this.found.length < limit) {
            this.found = new long[limit];
        }

        final long[] first = this.found;
        final long[] touching = this.touching;
        final long[] steps = this.steps;
        final long wanted = this.stepsAcross(box);
        int count = 0;
        for (int block = 0; block < this.places; block += 1 << BLOCK_SHIFT) {
            long candidates = 0L;
            for (long left = columns; left != 0L; left &= left - 1L) {
                candidates |= touching[block | Long.numberOfTrailingZeros(left)];
            }

            for (; candidates != 0L; candidates &= candidates - 1L) {
                final int place = block | Long.numberOfTrailingZeros(candidates);
                // once there are enough, nobody who comes after all of them is looked at
                final long order = this.orders[place];
                if (count >= limit && order > first[limit - 1]) {
                    count = limit + 1;
                    continue;
                }
                if ((steps[place] - wanted & SPARE) != SPARE || !this.intersects(place, box)) {
                    continue;
                }

                final int section = (int) (order >>> SECTION_SHIFT);
                if (section < minSection || section > maxSection) {
                    continue;
                }

                int to = count;
                if (to < limit) {
                    ++count;
                } else {
                    count = limit + 1;
                    to = limit - 1;
                }
                for (; to > 0 && first[to - 1] > order; --to) {
                    first[to] = first[to - 1];
                }
                first[to] = order;
            }
        }
        return count;
    }

    /**
     * Gets one of the first few who were found
     *
     * @param index
     *     how many come before, less than were wanted
     *
     * @return one that {@link #get(long)} takes
     */
    public long first(final int index) {
        return this.found[index];
    }

    /**
     * Gets someone who was found
     *
     * @param found
     *     one of those {@link #find(AABB, long, int, int)} gave
     *
     * @return the entity, or {@code null} if it is gone by now
     */
    public @Nullable Entity get(final long found) {
        final int place = (int) found & (1 << PLACE_BITS) - 1;
        return this.orders[place] == found ? this.entities[place] : null;
    }

    private int count(final EntityKind kind) {
        int free = -1;
        for (int index = 0; index < this.kindsUsed; ++index) {
            if (this.kinds[index] == kind) {
                ++this.kindCounts[index];
                return index;
            }
            if (this.kindCounts[index] == 0) {
                free = index;
            }
        }

        if (free == -1) {
            free = this.kindsUsed++;
            if (free == this.kinds.length) {
                this.kinds = Arrays.copyOf(this.kinds, free << 1);
                this.kindCounts = Arrays.copyOf(this.kindCounts, free << 1);
            }
        }
        this.kinds[free] = kind;
        this.kindCounts[free] = 1;
        return free;
    }

    /**
     * Gets if there is something of some kinds
     *
     * @param wanted
     *     tells the kinds
     *
     * @return {@code true} if there is, {@code false} otherwise
     */
    public boolean holds(final Predicate<EntityKind> wanted) {
        for (int index = 0; index < this.kindsUsed; ++index) {
            if (this.kindCounts[index] != 0 && wanted.test(this.kinds[index])) {
                return true;
            }
        }
        return false;
    }

    /**
     * Gets what an entity is
     *
     * @param place
     *     its place
     *
     * @return its kind
     */
    public EntityKind kindAt(final int place) {
        return this.kinds[this.kindAt[place]];
    }

    /**
     * Moves an entity
     *
     * @param place
     *     its place
     * @param x
     *     where it is now
     * @param y
     *     where it is now
     * @param z
     *     where it is now
     */
    public void move(final int place, final double x, final double y, final double z) {
        final int first = place * AXES;
        this.positions[first] = x;
        this.positions[first + 1] = y;
        this.positions[first + 2] = z;
    }

    /**
     * Gets how far an entity is from somewhere
     *
     * @param place
     *     its place
     * @param x
     *     where that is
     * @param y
     *     where that is
     * @param z
     *     where that is
     *
     * @return the squared distance, the same one {@link Vec3#distanceToSqr(Vec3)} gives
     */
    public double distanceToSqr(final int place, final double x, final double y, final double z) {
        final int first = place * AXES;
        final double distanceX = this.positions[first] - x;
        final double distanceY = this.positions[first + 1] - y;
        final double distanceZ = this.positions[first + 2] - z;
        return distanceX * distanceX + distanceY * distanceY + distanceZ * distanceZ;
    }

    /**
     * Follows the life of an entity
     *
     * @param place
     *     its place
     * @param life
     *     if it is alive, one of the constants here
     */
    public void setLife(final int place, final byte life) {
        this.lives[place] = life;
    }

    /**
     * Gets if an entity is alive
     *
     * @param place
     *     its place
     *
     * @return one of the constants here
     */
    public byte lifeAt(final int place) {
        return this.lives[place];
    }

    /**
     * Gives a place back
     *
     * @param place
     *     the place, which nobody may ask about anymore
     */
    public void remove(final int place) {
        if (this.unusedCount == this.unused.length) {
            this.unused = Arrays.copyOf(this.unused, this.unused.length << 1);
        }
        this.unused[this.unusedCount++] = place;
        if (this.touching != null) {
            this.touch(this.touching, place, this.columns[place]);
        }
        this.columns[place] = 0L;
        this.entities[place] = null;
        final int kind = this.kindAt[place];
        if (--this.kindCounts[kind] == 0) {
            this.kinds[kind] = null;
        }
    }

    /**
     * Moves a box
     *
     * @param place
     *     the place of the box
     * @param box
     *     what it is now
     */
    public void set(final int place, final AABB box) {
        final double[] sides = this.sides;
        final int first = place * SIDES;
        sides[first] = box.minX;
        sides[first + 1] = box.minY;
        sides[first + 2] = box.minZ;
        sides[first + 3] = box.maxX;
        sides[first + 4] = box.maxY;
        sides[first + 5] = box.maxZ;
        final int minX = step(box.minX - this.minX);
        final int minZ = step(box.minZ - this.minZ);
        final int maxX = step(box.maxX - this.minX);
        final int maxZ = step(box.maxZ - this.minZ);
        this.steps[place] = SPARE | pack(LAST_STEP - minX, maxX, LAST_STEP - minZ, maxZ, LAST_STEP - height(box.minY), height(box.maxY));
        final long columns = columnsBetween(minX >> COLUMN_STEP_SHIFT, minZ >> COLUMN_STEP_SHIFT, maxX >> COLUMN_STEP_SHIFT, maxZ >> COLUMN_STEP_SHIFT);
        final long changed = this.columns[place] ^ columns;
        if (changed != 0L) {
            this.columns[place] = columns;
            if (this.touching != null) {
                this.touch(this.touching, place, changed);
            }
        }
    }

    /**
     * Gets the columns of the chunk a box touches, where what is outside the chunk counts as its outermost ones: two
     * boxes that share none never intersect
     *
     * @param box
     *     the box
     *
     * @return a bit for each column, two blocks wide
     */
    public long columnsOf(final AABB box) {
        final int minX = column(box.minX - this.minX);
        final int minZ = column(box.minZ - this.minZ);
        final int maxX = column(box.maxX - this.minX);
        final int maxZ = column(box.maxZ - this.minZ);
        return columnsBetween(minX, minZ, maxX, maxZ);
    }

    private static long columnsBetween(final int minX, final int minZ, final int maxX, final int maxZ) {
        if (maxX < minX || maxZ < minZ) {
            return 0L;
        }

        final long row = (2L << maxX) - (1L << minX);
        return row * (FIRST_OF_EACH_ROW << (minZ << 3) & FIRST_OF_EACH_ROW >>> (7 - maxZ << 3));
    }

    // what the steps of a box must reach, each no smaller, to intersect this one
    private long stepsAcross(final AABB box) {
        return pack(
            LAST_STEP - step(box.maxX - this.minX), step(box.minX - this.minX),
            LAST_STEP - step(box.maxZ - this.minZ), step(box.minZ - this.minZ),
            LAST_STEP - height(box.maxY), height(box.minY)
        );
    }

    private static long pack(final int first, final int second, final int third, final int fourth, final int fifth, final int sixth) {
        return ((long) first << STEP_BITS | second) << (STEP_BITS << 1) << (STEP_BITS << 1)
            | ((long) third << STEP_BITS | fourth) << (STEP_BITS << 1)
            | ((long) fifth << STEP_BITS | sixth);
    }

    // rounding down never changes which of two is greater, it only makes some equal
    private static int step(final double block) {
        return Math.clamp((int) (block * STEPS_IN_BLOCK), 0, LAST_STEP);
    }

    private static int height(final double block) {
        return Math.clamp((long) Mth.floor(block) - LOWEST_STEP, 0, LAST_STEP);
    }

    private static int column(final double block) {
        return Math.clamp((int) block, 0, LAST_BLOCK) >> COLUMN_SHIFT;
    }

    /**
     * Gets if a box intersects another one
     *
     * @param place
     *     the place of the box
     * @param box
     *     the other box
     * @param columns
     *     what {@link #columnsOf(AABB)} gives for the other box
     *
     * @return {@code true} if it does, {@code false} otherwise
     */
    public boolean intersects(final int place, final AABB box, final long columns) {
        return (this.columns[place] & columns) != 0L && this.intersects(place, box);
    }

    /**
     * Gets if a box intersects another one, the same as {@link AABB#intersects(AABB)} does
     *
     * @param place
     *     the place of the box
     * @param box
     *     the other box
     *
     * @return {@code true} if it does, {@code false} otherwise
     */
    public boolean intersects(final int place, final AABB box) {
        final double[] sides = this.sides;
        final int first = place * SIDES;
        return sides[first] < box.maxX && sides[first + 3] > box.minX
            && sides[first + 2] < box.maxZ && sides[first + 5] > box.minZ
            && sides[first + 1] < box.maxY && sides[first + 4] > box.minY;
    }
}
