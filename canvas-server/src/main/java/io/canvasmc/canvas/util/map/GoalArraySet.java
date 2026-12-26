package io.canvasmc.canvas.util.map;

import java.util.AbstractSet;
import java.util.Arrays;
import java.util.Iterator;
import java.util.NoSuchElementException;
import net.minecraft.world.entity.ai.goal.GoalSelector;
import net.minecraft.world.entity.ai.goal.WrappedGoal;

/**
 * The goals of one selector in the order they were added. A mob has a handful, and its selector walks all
 * of them every other tick. Each change makes a new array, so a walk sees that one happened under it.
 */
public final class GoalArraySet extends AbstractSet<WrappedGoal> {

    private static final WrappedGoal[] EMPTY = {};

    private final GoalSelector selector;
    private WrappedGoal[] goals = EMPTY;

    public GoalArraySet(final GoalSelector selector) {
        this.selector = selector;
    }

    public WrappedGoal[] raw() {
        return this.goals;
    }

    /**
     * Where a walk that had reached {@code index} of {@code walked} stands in the goals there are now. One
     * that had reached the last is over, whatever that goal added.
     */
    public int resume(final WrappedGoal[] walked, final int index) {
        if (index + 1 == walked.length) {
            return this.goals.length - 1;
        }

        for (int i = index; i >= 0; --i) {
            for (int at = 0; at < this.goals.length; ++at) {
                if (this.goals[at] == walked[i]) {
                    return at;
                }
            }
        }
        return -1;
    }

    private int find(final Object goal) {
        for (int i = 0; i < this.goals.length; ++i) {
            if (this.goals[i].equals(goal)) {
                return i;
            }
        }
        return -1;
    }

    private void removeAt(final int index) {
        final WrappedGoal removed = this.goals[index];
        final WrappedGoal[] left = new WrappedGoal[this.goals.length - 1];
        System.arraycopy(this.goals, 0, left, 0, index);
        System.arraycopy(this.goals, index + 1, left, index, left.length - index);
        this.goals = left;
        removed.canvas$leave(this.selector);
    }

    @Override
    public int size() {
        return this.goals.length;
    }

    @Override
    public boolean contains(final Object goal) {
        return this.find(goal) != -1;
    }

    @Override
    public boolean add(final WrappedGoal goal) {
        if (this.find(goal) != -1) {
            return false;
        }

        final WrappedGoal[] added = Arrays.copyOf(this.goals, this.goals.length + 1);
        added[this.goals.length] = goal;
        this.goals = added;
        goal.canvas$join(this.selector);
        return true;
    }

    @Override
    public boolean remove(final Object goal) {
        final int index = this.find(goal);
        if (index == -1) {
            return false;
        }

        this.removeAt(index);
        return true;
    }

    @Override
    public void clear() {
        while (this.goals.length != 0) {
            this.removeAt(this.goals.length - 1);
        }
    }

    @Override
    public Iterator<WrappedGoal> iterator() {
        return new Iterator<>() {
            private WrappedGoal[] walked = GoalArraySet.this.goals;
            private int index = -1;
            private boolean removable;

            private void catchUp() {
                if (this.walked != GoalArraySet.this.goals) {
                    this.index = GoalArraySet.this.resume(this.walked, this.index);
                    this.walked = GoalArraySet.this.goals;
                    this.removable = false;
                }
            }

            @Override
            public boolean hasNext() {
                this.catchUp();
                return this.index + 1 < this.walked.length;
            }

            @Override
            public WrappedGoal next() {
                if (!this.hasNext()) {
                    throw new NoSuchElementException();
                }

                this.removable = true;
                return this.walked[++this.index];
            }

            @Override
            public void remove() {
                this.catchUp();
                if (!this.removable) {
                    throw new IllegalStateException();
                }

                GoalArraySet.this.removeAt(this.index--);
                this.walked = GoalArraySet.this.goals;
                this.removable = false;
            }
        };
    }
}
