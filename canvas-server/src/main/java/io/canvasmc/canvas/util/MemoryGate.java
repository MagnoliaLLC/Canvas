package io.canvasmc.canvas.util;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.ai.behavior.declarative.MemoryCondition;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import org.jspecify.annotations.Nullable;

/**
 * The memory conditions a behavior built from pure memory reads checks before anything else, tested
 * straight off the brain's memory bits. A failed test means the behavior cannot start, and nothing it
 * would have run has run: no closure, no random draw, no write.
 *
 * @param lowKnown
 *     the memories the brain has to know, a bit for each of the first 64 types
 * @param highKnown
 *     the same for the 64 types after them
 * @param lowChecked
 *     the memories that have to be there or not
 * @param highChecked
 *     the same for the 64 types after them
 * @param lowPresent
 *     those of them that have to be there
 * @param highPresent
 *     the same for the 64 types after them
 *
 * @implNote Mobs of a kind have equal gates, so there is only one of each.
 */
public record MemoryGate(long lowKnown, long highKnown, long lowChecked, long highChecked, long lowPresent, long highPresent) {
    /** How many memory types a gate can tell apart */
    public static final int MOST_TYPES = Long.SIZE * 2;

    private static final AtomicInteger NEXT_INDEX = new AtomicInteger();
    private static final ConcurrentHashMap<MemoryGate, MemoryGate> GATES = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<List<List<Object>>, @Nullable MemoryGate[][]> SETS = new ConcurrentHashMap<>();
    private static final Object UNGATED = new Object();

    /**
     * The next memory type's index, handed out once per type as each is constructed.
     */
    public static int nextIndex() {
        return NEXT_INDEX.getAndIncrement();
    }

    /**
     * The gate for a behavior built from memory conditions, {@code null} if it has none or they can't be told here.
     */
    public static @Nullable MemoryGate of(final List<MemoryCondition<?, ?>> conditions) {
        if (conditions.isEmpty()) {
            return null;
        }

        final Map<MemoryModuleType<?>, MemoryStatus> statuses = new java.util.HashMap<>();
        for (final MemoryCondition<?, ?> condition : conditions) {
            final @Nullable MemoryStatus status = switch (condition) {
                case MemoryCondition.Present<?> _ -> MemoryStatus.VALUE_PRESENT;
                case MemoryCondition.Absent<?> _ -> MemoryStatus.VALUE_ABSENT;
                case MemoryCondition.Registered<?> _ -> MemoryStatus.REGISTERED;
                default -> null; // a condition this does not know how to test
            };
            final @Nullable MemoryStatus other = status == null ? null : statuses.putIfAbsent(condition.memory(), status);
            if (status == null || other != null && other != status) {
                return null;
            }
        }
        return of(statuses);
    }

    /**
     * The gate for a behavior that names each memory it needs and the state it needs it in, {@code null} if they can't be told here.
     */
    public static @Nullable MemoryGate of(final Map<MemoryModuleType<?>, MemoryStatus> conditions) {
        final long[] known = new long[2];
        final long[] checked = new long[2];
        final long[] present = new long[2];
        for (final Map.Entry<MemoryModuleType<?>, MemoryStatus> condition : conditions.entrySet()) {
            final int index = condition.getKey().canvas$index;
            if (index >= MOST_TYPES) {
                return null;
            }

            final int word = index >> 6;
            known[word] |= 1L << index;
            if (condition.getValue() != MemoryStatus.REGISTERED) {
                checked[word] |= 1L << index;
            }
            if (condition.getValue() == MemoryStatus.VALUE_PRESENT) {
                present[word] |= 1L << index;
            }
        }
        final MemoryGate gate = new MemoryGate(known[0], known[1], checked[0], checked[1], present[0], present[1]);
        final @Nullable MemoryGate same = GATES.putIfAbsent(gate, gate);
        return same == null ? gate : same;
    }

    /**
     * The gates of some behaviors, where every brain with equal ones gets the same arrays, as all of them are read each tick.
     *
     * @param sets
     *     the behaviors, set by set
     *
     * @return the gate of each, {@code null} for those without one
     */
    public static @Nullable MemoryGate[][] of(final Iterable<? extends Iterable<? extends BehaviorControl<?>>> sets) {
        final List<List<Object>> key = new java.util.ArrayList<>();
        for (final Iterable<? extends BehaviorControl<?>> set : sets) {
            final List<Object> gates = new java.util.ArrayList<>();
            for (final BehaviorControl<?> behavior : set) {
                gates.add(java.util.Objects.requireNonNullElse(behavior.canvas$memoryGate(), UNGATED));
            }
            key.add(gates);
        }
        return SETS.computeIfAbsent(key, gates -> gates.stream()
            .map(set -> set.stream().map(gate -> gate == UNGATED ? null : (MemoryGate) gate).toArray(MemoryGate[]::new))
            .toArray(MemoryGate[][]::new));
    }

    /**
     * Gets if a brain remembers what it has to, and nothing it must not.
     */
    public boolean test(final Brain<?> brain) {
        return (brain.canvas$lowPresent & this.lowChecked) == this.lowPresent && (brain.canvas$highPresent & this.highChecked) == this.highPresent
            && (brain.canvas$lowKnown & this.lowKnown) == this.lowKnown && (brain.canvas$highKnown & this.highKnown) == this.highKnown;
    }
}
