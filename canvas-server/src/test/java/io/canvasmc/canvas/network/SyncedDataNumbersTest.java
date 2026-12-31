package io.canvasmc.canvas.network;

import java.util.List;
import java.util.Optional;
import java.util.Random;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SyncedDataHolder;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Pose;
import org.bukkit.support.environment.Normal;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Checks that the number of a synced value is always that of the value it holds.
 */
@Normal
public class SyncedDataNumbersTest {
    private static final class Holder implements SyncedDataHolder {
        private static final EntityDataAccessor<Byte> FLAGS = SynchedEntityData.defineId(Holder.class, EntityDataSerializers.BYTE);
        private static final EntityDataAccessor<Integer> COUNT = SynchedEntityData.defineId(Holder.class, EntityDataSerializers.INT);
        private static final EntityDataAccessor<Float> HEALTH = SynchedEntityData.defineId(Holder.class, EntityDataSerializers.FLOAT);
        private static final EntityDataAccessor<Boolean> SILENT = SynchedEntityData.defineId(Holder.class, EntityDataSerializers.BOOLEAN);
        private static final EntityDataAccessor<Pose> POSE = SynchedEntityData.defineId(Holder.class, EntityDataSerializers.POSE);
        private static final EntityDataAccessor<Optional<Component>> NAME = SynchedEntityData.defineId(Holder.class, EntityDataSerializers.OPTIONAL_COMPONENT);

        private final SynchedEntityData data;

        private Holder() {
            final SynchedEntityData.Builder builder = new SynchedEntityData.Builder(this);
            builder.define(FLAGS, (byte) -3);
            builder.define(COUNT, 7);
            builder.define(HEALTH, 1.5F);
            builder.define(SILENT, true);
            builder.define(POSE, Pose.SITTING);
            builder.define(NAME, Optional.empty());
            this.data = builder.build();
        }

        @Override
        public void onSyncedDataUpdated(final EntityDataAccessor<?> accessor) {
            this.check();
        }

        @Override
        public void onSyncedDataUpdated(final List<SynchedEntityData.DataValue<?>> updatedItems) {
            this.check();
        }

        private void check() {
            assertEquals(this.data.get(FLAGS), (byte) this.data.canvas$getNumber(FLAGS));
            assertEquals(this.data.get(COUNT), this.data.canvas$getNumber(COUNT));
            assertEquals(this.data.get(HEALTH), Float.intBitsToFloat(this.data.canvas$getNumber(HEALTH)));
            assertEquals(this.data.get(SILENT), this.data.canvas$getNumber(SILENT) != 0);
            assertEquals(this.data.get(POSE).id(), this.data.canvas$getNumber(POSE));
            assertEquals(this.data.get(NAME).isPresent(), this.data.canvas$getNumber(NAME) != 0);
        }
    }

    @RepeatedTest(4)
    public void followEveryChange(final RepetitionInfo repetition) {
        final Random random = new Random(repetition.getCurrentRepetition());
        final Holder holder = new Holder();
        final Holder other = new Holder();
        holder.check();
        for (int step = 0; step < 5_000; ++step) {
            switch (random.nextInt(6)) {
                case 0 -> holder.data.set(Holder.FLAGS, (byte) random.nextInt());
                case 1 -> holder.data.set(Holder.COUNT, random.nextInt());
                case 2 -> holder.data.set(Holder.HEALTH, random.nextInt(10) == 0 ? Float.NaN : random.nextFloat() * 40.0F);
                case 3 -> holder.data.set(Holder.SILENT, random.nextBoolean());
                case 4 -> holder.data.set(Holder.POSE, Pose.values()[random.nextInt(Pose.values().length)], random.nextBoolean());
                default -> holder.data.set(Holder.NAME, random.nextBoolean() ? Optional.of(Component.literal("name")) : Optional.empty());
            }
            holder.check();
            if (random.nextInt(20) == 0 && holder.data.isDirty()) {
                other.data.assignValues(holder.data.packDirty());
                other.check();
            }
        }
    }
}
