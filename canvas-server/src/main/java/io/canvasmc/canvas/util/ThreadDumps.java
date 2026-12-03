package io.canvasmc.canvas.util;

import java.lang.management.LockInfo;
import java.lang.management.ManagementFactory;
import java.lang.management.MonitorInfo;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/**
 * Writes what a stuck thread is doing: its stack, the monitors it holds, what it waits on, the chain of threads holding
 * what it waits on, and the plugin jars on its stack.
 * <p>
 * A plugin's classes are loaded by a class loader named for the plugin's jar file, so a stack frame names the jar its
 * code came from without asking the plugin manager, which a stuck thread may be holding.
 * <p>
 * The {@code java.util.concurrent} locks a thread holds are not listed: collecting them makes the JVM walk the whole
 * heap at a safepoint for every thread asked about, which stalls every region while one is stuck. A wait on such a
 * lock is still followed to the thread holding it.
 */
public final class ThreadDumps {

    private static final int MAX_OWNER_CHAIN = 8;

    private ThreadDumps() {
    }

    /**
     * Returns the thread's state with the monitors it holds, or {@code null} once it has ended or when it is a virtual
     * thread. {@link ThreadMXBean#getThreadInfo(long, int)} collects no monitors, so a dump made from it lists none.
     */
    public static @Nullable ThreadInfo info(final long threadId) {
        final ThreadMXBean bean = ManagementFactory.getThreadMXBean();
        final ThreadInfo[] infos = bean.getThreadInfo(new long[]{threadId}, bean.isObjectMonitorUsageSupported(), false, Integer.MAX_VALUE);
        return infos.length == 0 ? null : infos[0];
    }

    /**
     * Writes the thread, then each thread in the chain holding what the one before it waits on, a monitor or a
     * {@code java.util.concurrent} lock alike, stopping at a thread that waits on nothing held, at a thread already
     * written or after {@value #MAX_OWNER_CHAIN} threads. Each thread is read at its own instant, so a thread met twice
     * is called a deadlock only when the JVM's own deadlock search finds it in one.
     */
    public static void dumpWithOwners(final ThreadInfo stuck, final Consumer<String> out) {
        final Set<Long> written = new HashSet<>();
        ThreadInfo current = stuck;
        for (int depth = 0; depth < MAX_OWNER_CHAIN; ++depth) {
            if (!written.add(current.getThreadId())) {
                out.accept(isDeadlocked(current.getThreadId())
                    ? "Deadlock: thread '" + current.getThreadName() + "' (" + current.getThreadId() + ") was already written above"
                    : "Thread '" + current.getThreadName() + "' (" + current.getThreadId() + ") was already written above; it moved on between the reads, so this is no deadlock");
                return;
            }
            if (depth != 0) {
                out.accept("Held by:");
            }
            dump(current, out);
            final long owner = current.getLockOwnerId();
            if (owner == -1L || depth + 1 == MAX_OWNER_CHAIN) {
                return;
            }
            final ThreadInfo next = info(owner);
            if (next == null) {
                out.accept("Held by: thread '" + current.getLockOwnerName() + "' (" + owner + "), whose stack is not available (a virtual thread, or a thread that has ended)");
                return;
            }
            current = next;
        }
    }

    private static boolean isDeadlocked(final long threadId) {
        final ThreadMXBean bean = ManagementFactory.getThreadMXBean();
        final long[] deadlocked = bean.isSynchronizerUsageSupported() ? bean.findDeadlockedThreads() : bean.findMonitorDeadlockedThreads();
        if (deadlocked == null) {
            return false;
        }
        for (final long id : deadlocked) {
            if (id == threadId) {
                return true;
            }
        }
        return false;
    }

    /**
     * Writes the thread's name and state, what it waits on and who holds it, the monitors it holds with the frame that
     * took each, the plugin jars on its stack and the stack itself.
     */
    public static void dump(final ThreadInfo thread, final Consumer<String> out) {
        out.accept("Thread: " + thread.getThreadName() + " (" + thread.getThreadId() + ")");
        out.accept("\tState: " + thread.getThreadState() + " | Suspended: " + thread.isSuspended() + " | Native: " + thread.isInNative());

        final LockInfo waitingOn = thread.getLockInfo();
        if (waitingOn != null) {
            final String owner = thread.getLockOwnerName() == null ? "" : " held by '" + thread.getLockOwnerName() + "' (" + thread.getLockOwnerId() + ")";
            out.accept("\tWaiting on: " + waitingOn + owner);
        }

        final StackTraceElement[] stack = thread.getStackTrace();
        final MonitorInfo[] monitors = thread.getLockedMonitors();
        if (monitors.length > 0) {
            out.accept("\tHolds " + monitors.length + " monitor(s):");
            for (final MonitorInfo monitor : monitors) {
                out.accept("\t\t" + monitor + " taken at " + monitor.getLockedStackFrame());
            }
        }

        final List<String> jars = pluginJars(stack);
        if (!jars.isEmpty()) {
            out.accept("\tSuspected plugin jar: " + jars.getFirst() + " (innermost plugin frame: " + firstFrameOf(stack, jars.getFirst()) + ")");
            if (jars.size() > 1) {
                out.accept("\tOther plugin jars on the stack: " + String.join(", ", jars.subList(1, jars.size())));
            }
        }

        out.accept("\tStack:");
        for (final StackTraceElement element : stack) {
            out.accept("\t\t" + element);
        }
    }

    /**
     * Returns the plugin jars whose code is on the stack, innermost first, each once. A frame is a plugin's when its
     * class loader is named for a jar file, as Paper names every plugin class loader.
     */
    public static List<String> pluginJars(final StackTraceElement[] stack) {
        final Set<String> jars = new LinkedHashSet<>();
        for (final StackTraceElement element : stack) {
            final String loader = element.getClassLoaderName();
            if (loader != null && loader.endsWith(".jar")) {
                jars.add(loader);
            }
        }
        return new ArrayList<>(jars);
    }

    /**
     * Returns the plugin jars whose code is on the throwable's stack or the stack of any of its causes, innermost
     * frame of the outermost throwable first, each once.
     */
    public static List<String> pluginJars(final Throwable thrown) {
        final Set<String> jars = new LinkedHashSet<>();
        final Set<Throwable> seen = new HashSet<>();
        for (Throwable current = thrown; current != null && seen.add(current); current = current.getCause()) {
            jars.addAll(pluginJars(current.getStackTrace()));
        }
        return new ArrayList<>(jars);
    }

    private static String firstFrameOf(final StackTraceElement[] stack, final String jar) {
        for (final StackTraceElement element : stack) {
            if (jar.equals(element.getClassLoaderName())) {
                return element.toString();
            }
        }
        return "unknown";
    }

    /**
     * Runs the step on the calling thread, and while it runs past the given time writes the calling thread's dump,
     * with the chain of lock owners, once per period. It never interrupts the step: it only says where it hangs. When
     * no thread can be started to watch, the step runs unwatched.
     */
    public static void watch(final String step, final long periodSeconds, final Consumer<String> out, final Runnable task) {
        final Thread stepThread = Thread.currentThread();
        final Watch watch = new Watch();
        final Thread watcher = Thread.ofPlatform().daemon().name("Canvas Hung Step Watch").unstarted(() -> {
            final long start = System.nanoTime();
            for (;;) {
                try {
                    Thread.sleep(TimeUnit.SECONDS.toMillis(periodSeconds));
                } catch (final InterruptedException _) {
                    return;
                }
                if (watch.done) {
                    return;
                }
                final ThreadInfo info = info(stepThread.threadId());
                if (info == null || watch.done) {
                    return;
                }
                out.accept(step + " has not finished after " + TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start) + "s; nothing will be interrupted, it is still waited for:");
                dumpWithOwners(info, out);
            }
        });
        try {
            watcher.start();
        } catch (final Throwable throwable) {
            out.accept("Could not start a thread to watch '" + step + "', so it runs unwatched: " + throwable);
        }
        try {
            task.run();
        } finally {
            watch.done = true;
            watcher.interrupt();
        }
    }

    private static final class Watch {

        private volatile boolean done;
    }
}
