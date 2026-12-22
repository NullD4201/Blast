package blast.impl;

import blast.gate.CompatGate;
import blast.gate.GateOwner;
import blast.gate.GateOwners;
import ca.spottedleaf.moonrise.common.util.TickThread;
import io.papermc.paper.threadedregions.RegionizedServer;
import java.util.Objects;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.jspecify.annotations.Nullable;

/** Implements {@link blast.threads.BlastThreads}. */
public final class Threads {

    private Threads() {}

    public static boolean isOwned(final ServerLevel level, final int chunkX, final int chunkZ) {
        return TickThread.isTickThreadFor(level, chunkX, chunkZ);
    }

    public static boolean isOwned(final Entity entity) {
        return TickThread.isTickThreadFor(entity);
    }

    public static void runAt(final ServerLevel level, final int chunkX, final int chunkZ, final Runnable task) {
        Objects.requireNonNull(task, "task");
        if (isOwned(level, chunkX, chunkZ)) {
            task.run();
        } else {
            RegionizedServer.getInstance().taskQueue.queueTickTaskQueue(level, chunkX, chunkZ, wrap(task, caller()));
        }
    }

    public static void runFor(final Entity entity, final Runnable task, final Runnable removed) {
        Objects.requireNonNull(task, "task");
        Objects.requireNonNull(removed, "removed");
        if (!entity.isRemoved() && isOwned(entity)) {
            task.run();
            return;
        }
        final GateOwner owner = caller();
        final Runnable retired = wrap(removed, owner);
        final Runnable run = wrap(task, owner);
        if (!entity.getBukkitEntity().taskScheduler.schedule(current -> run.run(), current -> retired.run(), 1L)) {
            retired.run();
        }
    }

    /** The mod whose code has to be serialized, or null if it runs in several regions at the same time. */
    private static @Nullable GateOwner caller() {
        if (TickThread.isTickThread()) {
            return CompatGate.currentOwner();
        }
        // other threads never have the gate. The class of the task would not help, because a Mixin is part of Minecraft
        final GateOwner owner = GateOwners.calling();
        return owner == null || owner.parallel() ? null : owner;
    }

    private static Runnable wrap(final Runnable task, final @Nullable GateOwner owner) {
        final CauseNode cause = Causes.capture();
        return () -> {
            final CauseNode previous = Causes.resume(cause);
            try {
                if (owner != null && TickThread.isTickThread()) {
                    CompatGate.run(owner, task);
                } else {
                    task.run();
                }
            } catch (final Throwable thr) {
                Owner.LOGGER.error("The task {} generated an exception", task, thr);
            } finally {
                Causes.restore(previous);
            }
        };
    }
}
