package io.canvasmc.canvas.util;

import it.unimi.dsi.fastutil.HashCommon;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.PathType;
import org.jspecify.annotations.Nullable;

/**
 * What one path search found out about each block it looked at. A search mostly asks for the type, the
 * floor and the node of one block in a row, so they share a place, and a place remembers which search
 * it belongs to, so the next one starts without clearing anything.
 */
public final class PathPlaces {

    private static final int FEWEST = 2048;
    private static final int MOST_KEPT = 8192; // a search that went past half of this gives the larger table back
    private static final int LONGS_SHIFT = 2; // two places in a cache line

    // of the longs at a place
    private static final int POSITION = 0;
    private static final int SEARCH_AND_TYPE = 1; // the search, whose node it has, and the type: one more than its ordinal, 0 is not known
    private static final int FLOOR = 2;
    private static final int NODES_SHIFT = 8;
    private static final int TYPE_MASK = (1 << NODES_SHIFT) - 1;

    private static final long NO_FLOOR = Double.doubleToRawLongBits(Double.NaN);
    private static final PathType[] TYPES = PathType.values();

    private long[] longs = new long[FEWEST << LONGS_SHIFT];
    private @Nullable Node[] nodes = new Node[FEWEST];
    private int search = 1;
    private int nodesOf; // counts the searches that use what the one before them knew
    private int taken;
    private int last;

    // where the position is, taking a place for it if it has none, which may replace the arrays
    private int placeOf(final long position) {
        final long[] longs = this.longs;
        final int last = this.last;
        if (longs[last << LONGS_SHIFT] == position && (int) (longs[(last << LONGS_SHIFT) + SEARCH_AND_TYPE] >>> 32) == this.search) {
            return last;
        }

        final int mask = this.nodes.length - 1;
        int place = (int) HashCommon.mix(position) & mask;
        while ((int) (longs[(place << LONGS_SHIFT) + SEARCH_AND_TYPE] >>> 32) == this.search) {
            if (longs[place << LONGS_SHIFT] == position) {
                this.last = place;
                return place;
            }
            place = place + 1 & mask;
        }

        if (++this.taken > this.nodes.length >> 1) {
            this.grow();
            return this.placeOf(position);
        }

        longs[place << LONGS_SHIFT] = position;
        longs[(place << LONGS_SHIFT) + SEARCH_AND_TYPE] = (long) this.search << 32;
        longs[(place << LONGS_SHIFT) + FLOOR] = NO_FLOOR;
        this.nodes[place] = null;
        this.last = place;
        return place;
    }

    private void grow() {
        final long[] longs = this.longs;
        final @Nullable Node[] nodes = this.nodes;
        this.longs = new long[longs.length << 1];
        this.nodes = new Node[nodes.length << 1];
        this.taken = 0;
        this.last = 0;
        for (int from = 0; from < nodes.length; from++) {
            final long searchAndType = longs[(from << LONGS_SHIFT) + SEARCH_AND_TYPE];
            if ((int) (searchAndType >>> 32) == this.search) {
                final int to = this.placeOf(longs[from << LONGS_SHIFT]);
                this.longs[(to << LONGS_SHIFT) + SEARCH_AND_TYPE] = searchAndType;
                this.longs[(to << LONGS_SHIFT) + FLOOR] = longs[(from << LONGS_SHIFT) + FLOOR];
                this.nodes[to] = nodes[from];
            }
        }
    }

    public @Nullable PathType type(final long position) {
        final int place = this.placeOf(position);
        final int type = (int) this.longs[(place << LONGS_SHIFT) + SEARCH_AND_TYPE] & TYPE_MASK;
        return type == 0 ? null : TYPES[type - 1];
    }

    public void type(final long position, final PathType type) {
        final int place = this.placeOf(position);
        final int at = (place << LONGS_SHIFT) + SEARCH_AND_TYPE;
        this.longs[at] = this.longs[at] & ~TYPE_MASK | type.ordinal() + 1;
    }

    // NaN if it is not known
    public double floor(final long position) {
        final int place = this.placeOf(position);
        return Double.longBitsToDouble(this.longs[(place << LONGS_SHIFT) + FLOOR]);
    }

    public void floor(final long position, final double floor) {
        final int place = this.placeOf(position);
        this.longs[(place << LONGS_SHIFT) + FLOOR] = Double.doubleToRawLongBits(floor);
    }

    public @Nullable Node node(final long position) {
        final int place = this.placeOf(position);
        return (int) this.longs[(place << LONGS_SHIFT) + SEARCH_AND_TYPE] >>> NODES_SHIFT == this.nodesOf ? this.nodes[place] : null;
    }

    public void node(final long position, final Node node) {
        final int place = this.placeOf(position);
        final int at = (place << LONGS_SHIFT) + SEARCH_AND_TYPE;
        this.longs[at] = this.longs[at] & (-1L << 32 | TYPE_MASK) | (long) this.nodesOf << NODES_SHIFT;
        this.nodes[place] = node;
    }

    // keeps the types and floors for a search that starts before anything can change
    public void forgetNodes() {
        if (++this.nodesOf == 1 << 32 - NODES_SHIFT || this.nodes.length > MOST_KEPT) {
            this.clear();
        }
    }

    public void clear() {
        this.nodesOf = 0;
        this.taken = 0;
        if (this.nodes.length > MOST_KEPT || ++this.search == 0) {
            this.longs = new long[FEWEST << LONGS_SHIFT];
            this.nodes = new Node[FEWEST];
            this.search = 1;
            this.last = 0;
        }
    }
}
