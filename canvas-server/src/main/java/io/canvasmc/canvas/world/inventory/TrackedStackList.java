package io.canvasmc.canvas.world.inventory;

import java.util.Arrays;
import java.util.Objects;
import net.minecraft.core.NonNullList;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

/**
 * A fixed container's slots, versioned on every change to what they hold.
 */
public final class TrackedStackList extends NonNullList<ItemStack> implements StackHolder {

    private int version;

    private TrackedStackList(final ItemStack[] slots) {
        super(new it.unimi.dsi.fastutil.objects.ObjectArrayList<>(slots), ItemStack.EMPTY);
    }

    public static TrackedStackList withSize(final int size) {
        final ItemStack[] slots = new ItemStack[size];
        Arrays.fill(slots, ItemStack.EMPTY);
        return new TrackedStackList(slots);
    }

    /**
     * The slots a stack lies in, or null when they aren't tracked or something else holds it too
     */
    public static @Nullable TrackedStackList holding(final ItemStack stack) {
        return stack.canvas$holders() instanceof TrackedStackList slots ? slots : null;
    }

    public int version() {
        return this.version;
    }

    /**
     * Takes back the two changes of a stack that was lowered for a transfer and got its count back when that failed
     */
    public void putBack(final int before) {
        if (this.version == before + 2) {
            this.version = before;
        }
    }

    @Override
    public void canvas$stackChanged() {
        ++this.version;
    }

    @Override
    public ItemStack set(final int index, final ItemStack element) {
        Objects.requireNonNull(element);
        final ItemStack previous = super.set(index, element);
        if (previous != element) {
            ++this.version;
            StackHolders.claim(element, this);
            this.releaseUnlessHeld(previous);
        }
        return previous;
    }

    @Override
    public void add(final int index, final ItemStack element) {
        super.add(index, element);
        ++this.version;
        StackHolders.claim(element, this);
    }

    @Override
    public ItemStack remove(final int index) {
        final ItemStack previous = super.remove(index);
        ++this.version;
        this.releaseUnlessHeld(previous);
        return previous;
    }

    private void releaseUnlessHeld(final ItemStack stack) {
        if (stack == ItemStack.EMPTY) {
            return;
        }
        for (int i = 0, size = this.size(); i < size; ++i) {
            if (this.get(i) == stack) {
                return;
            }
        }
        StackHolders.release(stack, this);
    }
}
