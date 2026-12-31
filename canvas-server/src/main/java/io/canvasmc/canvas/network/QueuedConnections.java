package io.canvasmc.canvas.network;

import com.mojang.logging.LogUtils;
import io.netty.channel.EventLoop;
import io.netty.util.concurrent.SingleThreadEventExecutor;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import net.minecraft.network.Connection;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * The connections one thread queued something for, each of which its event loop writes once this is handed over
 *
 * @implNote Every event loop gets one task for all of its connections, and takes what they were sent off their queues itself.
 *     A connection remembers the one it was last added to, so there is nothing to undo for it afterward.
 */
public final class QueuedConnections {
    private static final Logger LOGGER = LogUtils.getClassLogger();

    private final boolean flush;
    private final List<Batch> batches = new ArrayList<>();

    /**
     * Creates an empty one
     *
     * @param flush
     *     if the connections are flushed once written. If not, their event loops aren't woken up for it either.
     */
    public QueuedConnections(final boolean flush) {
        this.flush = flush;
    }

    /**
     * Adds the connection, for which something may still be queued until this is {@link #handOver handed over}
     *
     * @param connection
     *     the connection
     */
    public void add(final Connection connection) {
        final EventLoop eventLoop = connection.canvas$eventLoop();
        if (eventLoop == null) {
            return;
        }

        final EventLoop by = connection.canvas$isWrapped() ? null : eventLoop;
        for (final Batch batch : this.batches) {
            if (batch.eventLoop == by) {
                batch.connections.add(connection);
                return;
            }
        }

        final Batch batch = new Batch(by, this.flush, new ArrayList<>());
        batch.connections.add(connection);
        this.batches.add(batch);
    }

    /**
     * Has every event loop write its connections
     */
    public void handOver() {
        for (final Batch batch : this.batches) {
            try {
                if (batch.eventLoop == null) {
                    batch.run();
                } else if (!this.flush && batch.eventLoop instanceof final SingleThreadEventExecutor executor) {
                    executor.lazyExecute(batch);
                } else {
                    batch.eventLoop.execute(batch);
                }
            } catch (final RejectedExecutionException ignored) {
                // the server stops
            }
        }
        this.batches.clear();
    }

    // without an event loop, whoever hands them over takes what they were sent off their queues
    private record Batch(@Nullable EventLoop eventLoop, boolean flush, List<Connection> connections) implements Runnable {
        @Override
        public void run() {
            for (final Connection connection : this.connections) {
                try {
                    connection.canvas$writeQueued(this.flush);
                } catch (final Throwable throwable) {
                    LOGGER.error("Failed to write what {} was sent", connection.getRemoteAddress(), throwable);
                }
            }
        }
    }
}
