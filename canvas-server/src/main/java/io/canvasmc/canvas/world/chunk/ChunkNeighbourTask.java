package io.canvasmc.canvas.world.chunk;

import ca.spottedleaf.concurrentutil.util.Priority;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkTaskScheduler;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.NewChunkHolder;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.task.ChunkProgressionTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.status.ChunkStatus;

// Canvas - only create chunk holders that are needed
// Creates the neighbours a chunk needs to generate, then schedules its generation. Never set as the generation task of
// the chunk, it only needs to run once the scheduling lock is released as the ticket lock must be acquired before it
public final class ChunkNeighbourTask extends ChunkProgressionTask {

    private final NewChunkHolder chunkHolder;
    private final ChunkStatus toStatus;

    public ChunkNeighbourTask(final ChunkTaskScheduler scheduler, final ServerLevel world, final int chunkX, final int chunkZ,
                              final NewChunkHolder chunkHolder, final ChunkStatus toStatus) {
        super(scheduler, world, chunkX, chunkZ);
        this.chunkHolder = chunkHolder;
        this.toStatus = toStatus;
    }

    @Override
    public boolean isScheduled() {
        return true;
    }

    @Override
    public ChunkStatus getTargetStatus() {
        return this.toStatus;
    }

    @Override
    public void schedule() {
        this.scheduler.canvas$scheduleWithNeighbours(this.chunkX, this.chunkZ, this.chunkHolder);
    }

    @Override
    public void cancel() {}

    @Override
    public Priority getPriority() {
        return Priority.NORMAL;
    }

    @Override
    public void lowerPriority(final Priority priority) {}

    @Override
    public void setPriority(final Priority priority) {}

    @Override
    public void raisePriority(final Priority priority) {}
}
