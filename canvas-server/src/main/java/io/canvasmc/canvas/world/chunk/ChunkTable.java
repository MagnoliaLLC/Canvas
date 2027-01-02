package io.canvasmc.canvas.world.chunk;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.PrimitiveIterator;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;

/**
 * What is known per chunk of a world, for every thread to look up without waiting for one that changes it.
 *
 * @implNote Chunks are kept by squares of {@value #SIDE} by {@value #SIDE}, so that looking up chunks next to each other reads
 *     the same few places in memory instead of a node per chunk. Changes wait for each other, as they are rare.
 */
public final class ChunkTable<V> {
    private static final int SIDE = 16;
    private static final int SIDE_SHIFT = 4;
    private static final int SIDE_MASK = SIDE - 1;
    private static final int FIRST_CAPACITY = 16;
    private static final long SQUARE_BITS = 0x0FFFFFFF_0FFFFFFFL;
    private static final VarHandle SQUARES = MethodHandles.arrayElementVarHandle(Square[].class);
    private static final VarHandle VALUES = MethodHandles.arrayElementVarHandle(Object[].class);
    private static final Square REMOVED = new Square(-1L); // no square has that key

    private volatile @Nullable Square[] squares = new Square[FIRST_CAPACITY]; // at least half of it is empty
    private int taken; // of the places above, also by those removed
    private int present; // squares
    private volatile int size;

    private static long squareKey(final long chunkKey) {
        return chunkKey >>> SIDE_SHIFT & SQUARE_BITS;
    }

    private static int indexIn(final long chunkKey) {
        return (int) (chunkKey & SIDE_MASK | (chunkKey >>> Integer.SIZE & SIDE_MASK) << SIDE_SHIFT);
    }

    private static int firstPlace(final long squareKey, final int capacity) {
        return (int) (squareKey * 0x9E3779B97F4A7C15L >>> Long.numberOfLeadingZeros(capacity) + 1);
    }

    private static @Nullable Square find(final @Nullable Square[] squares, final long squareKey) {
        final int mask = squares.length - 1;
        for (int place = firstPlace(squareKey, squares.length); ; place = place + 1 & mask) {
            final Square square = (Square) SQUARES.getAcquire(squares, place);
            if (square == null || square.key == squareKey) {
                return square;
            }
        }
    }

    /**
     * Gets what is known for a chunk
     *
     * @param chunkKey
     *     the chunk's key
     *
     * @return the value, or {@code null} if there is none
     */
    @SuppressWarnings("unchecked")
    public @Nullable V get(final long chunkKey) {
        final Square square = find(this.squares, squareKey(chunkKey));
        return square == null ? null : (V) VALUES.getAcquire(square.values, indexIn(chunkKey));
    }

    /**
     * Gets what is known for the chunks of a square area
     *
     * @param firstX
     *     the least x of the chunks
     * @param firstZ
     *     the least z of the chunks
     * @param side
     *     how many chunks the area is wide
     * @param into
     *     where the values go, by x and then z, {@code null} for none
     */
    public void read(final int firstX, final int firstZ, final int side, final @Nullable Object[] into) {
        final Square[] squares = this.squares;
        final int endX = firstX + side;
        final int endZ = firstZ + side;
        for (int z = firstZ; z < endZ; z = (z | SIDE_MASK) + 1) {
            for (int x = firstX; x < endX; x = (x | SIDE_MASK) + 1) {
                final Square square = find(squares, squareKey((long) z << Integer.SIZE | x & 0xFFFFFFFFL));
                final int lastX = Math.min(x | SIDE_MASK, endX - 1);
                final int lastZ = Math.min(z | SIDE_MASK, endZ - 1);
                for (int atX = x; atX <= lastX; atX++) {
                    int place = (atX - firstX) * side + z - firstZ;
                    for (int atZ = z; atZ <= lastZ; atZ++) {
                        into[place++] = square == null ? null : VALUES.getAcquire(square.values, (atZ & SIDE_MASK) << SIDE_SHIFT | atX & SIDE_MASK);
                    }
                }
            }
        }
    }

    /**
     * Gets the number of chunks with a value
     *
     * @return the number
     */
    public int size() {
        return this.size;
    }

    /**
     * Sets what is known for a chunk
     *
     * @param chunkKey
     *     the chunk's key
     * @param value
     *     the value
     *
     * @return the value it had before, or {@code null} if it had none
     */
    public synchronized @Nullable V put(final long chunkKey, final V value) {
        if (value == null) {
            throw new NullPointerException("value");
        }
        return this.set(chunkKey, value);
    }

    /**
     * Forgets what is known for a chunk
     *
     * @param chunkKey
     *     the chunk's key
     *
     * @return the value it had, or {@code null} if it had none
     */
    public synchronized @Nullable V remove(final long chunkKey) {
        return this.set(chunkKey, null);
    }

    /**
     * Changes what is known for a chunk, with no other change in between
     *
     * @param chunkKey
     *     the chunk's key
     * @param change
     *     gives the new value for the old one, each {@code null} for none, and may not change the table itself
     *
     * @return the new value
     */
    public synchronized @Nullable V compute(final long chunkKey, final UnaryOperator<@Nullable V> change) {
        final V value = change.apply(this.get(chunkKey));
        this.set(chunkKey, value);
        return value;
    }

    @SuppressWarnings("unchecked")
    private @Nullable V set(final long chunkKey, final @Nullable V value) {
        final long squareKey = squareKey(chunkKey);
        Square square = find(this.squares, squareKey);
        if (square == null) {
            if (value == null) {
                return null;
            }
            square = this.addSquare(squareKey);
        }

        final int index = indexIn(chunkKey);
        final V previous = (V) square.values[index];
        VALUES.setRelease(square.values, index, value);
        final int change = (value == null ? 0 : 1) - (previous == null ? 0 : 1);
        if (change != 0) {
            square.filled += change;
            this.size += change;
            if (square.filled == 0) {
                this.removeSquare(square);
            }
        }
        return previous;
    }

    private Square addSquare(final long squareKey) {
        if (this.taken + 1 > this.squares.length >> 1) {
            this.resize();
        }

        final Square[] squares = this.squares;
        final int mask = squares.length - 1;
        int place = firstPlace(squareKey, squares.length);
        while (squares[place] != null && squares[place] != REMOVED) {
            place = place + 1 & mask;
        }

        if (squares[place] == null) {
            ++this.taken;
        }
        ++this.present;
        final Square square = new Square(squareKey);
        SQUARES.setRelease(squares, place, square);
        return square;
    }

    private void removeSquare(final Square square) {
        final Square[] squares = this.squares;
        final int mask = squares.length - 1;
        int place = firstPlace(square.key, squares.length);
        while (squares[place] != square) {
            place = place + 1 & mask;
        }

        // not emptied, or a square behind it would no longer be found
        SQUARES.setRelease(squares, place, REMOVED);
        --this.present;
    }

    private void resize() {
        int capacity = FIRST_CAPACITY;
        while (this.present + 1 > capacity >> 2) {
            capacity <<= 1;
        }

        final Square[] resized = new Square[capacity];
        for (final Square square : this.squares) {
            if (square == null || square == REMOVED) {
                continue;
            }

            int place = firstPlace(square.key, capacity);
            while (resized[place] != null) {
                place = place + 1 & capacity - 1;
            }
            resized[place] = square;
        }
        this.squares = resized;
        this.taken = this.present;
    }

    /**
     * Gets an iterator over the chunks with a value, which may or may not see what changes meanwhile
     *
     * @return the iterator over their keys
     */
    public PrimitiveIterator.OfLong keyIterator() {
        final Entries<V> entries = new Entries<>(this.squares);
        return new PrimitiveIterator.OfLong() {
            @Override
            public boolean hasNext() {
                return entries.hasNext();
            }

            @Override
            public long nextLong() {
                entries.next();
                return entries.lastKey;
            }
        };
    }

    /**
     * Gets an iterator over the values, which may or may not see what changes meanwhile
     *
     * @return the iterator
     */
    public Iterator<V> valueIterator() {
        return new Entries<>(this.squares);
    }

    private static final class Square {
        private final long key;
        private final @Nullable Object[] values = new Object[SIDE * SIDE];
        private int filled;

        private Square(final long key) {
            this.key = key;
        }

        private long chunkKey(final int index) {
            return this.key << SIDE_SHIFT | index & SIDE_MASK | (long) (index >>> SIDE_SHIFT) << Integer.SIZE;
        }
    }

    private static final class Entries<V> implements Iterator<V> {
        private final @Nullable Square[] squares;
        private int place;
        private int index;
        private @Nullable V next;
        private long nextKey;
        private long lastKey;

        private Entries(final @Nullable Square[] squares) {
            this.squares = squares;
        }

        @Override
        @SuppressWarnings("unchecked")
        public boolean hasNext() {
            while (this.next == null && this.place < this.squares.length) {
                final Square square = (Square) SQUARES.getAcquire(this.squares, this.place);
                if (square == null || this.index == square.values.length) {
                    this.index = 0;
                    ++this.place;
                } else {
                    this.nextKey = square.chunkKey(this.index);
                    this.next = (V) VALUES.getAcquire(square.values, this.index++);
                }
            }
            return this.next != null;
        }

        @Override
        public V next() {
            if (!this.hasNext()) {
                throw new NoSuchElementException();
            }

            final V next = this.next;
            this.next = null;
            this.lastKey = this.nextKey;
            return next;
        }
    }
}
