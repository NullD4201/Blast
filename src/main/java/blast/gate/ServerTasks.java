package blast.gate;

import ca.spottedleaf.moonrise.common.util.TickThread;
import io.papermc.paper.threadedregions.RegionizedServer;
import io.papermc.paper.threadedregions.TickRegionScheduler;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Runs the tasks that plugins and mods give to {@code MinecraftServer#execute}, which has no main thread any more. */
public final class ServerTasks {

    private static final Logger LOGGER = LogManager.getLogger("Blast");

    /** Tasks whose plugin or mod is unknown, usually because a library wrapped them. */
    public static final GateOwner UNKNOWN = new GateOwner(GateOwner.Kind.PLATFORM, "server tasks", "");

    static {
        UNKNOWN.setParallel(false, "unknown origin");
    }

    private ServerTasks() {}

    private static GateOwner owner(final Runnable task) {
        final GateOwner owner = GateOwners.of(task.getClass());
        return owner == GateOwner.PLATFORM ? UNKNOWN : owner;
    }

    /** Runs the task now if the current thread is a region thread, and on the next global tick otherwise. */
    public static void execute(final Runnable task) {
        if (CompatGate.isHeld() || TickRegionScheduler.isTicking()
            || (Thread.currentThread() instanceof TickThread && RegionizedServer.getGlobalTickData().getCurrentTick() == 0L)) {
            CompatGate.run(owner(task), task);
        } else {
            schedule(task);
        }
    }

    public static void schedule(final Runnable task) {
        final blast.impl.CauseNode cause = blast.impl.Causes.capture();
        RegionizedServer.getInstance().addTask(() -> {
            final GateOwner owner = owner(task);
            final blast.impl.CauseNode previous = blast.impl.Causes.resume(cause, owner);
            try {
                CompatGate.run(owner, task);
            } catch (final Throwable thr) {
                LOGGER.error("Error executing task on the server", thr);
            } finally {
                blast.impl.Causes.restore(previous);
            }
        });
    }
}
