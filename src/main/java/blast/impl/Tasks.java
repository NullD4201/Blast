package blast.impl;

import blast.api.RegionTasks;
import blast.api.Registration;
import ca.spottedleaf.moonrise.common.util.TickThread;
import io.papermc.paper.threadedregions.RegionizedServer;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerLevel;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;
import org.purpurmc.purpur.util.MinecraftInternalPlugin;

record Tasks(Owner owner) implements RegionTasks {

    /** The schedulers need a plugin, but mods have none. The owner is entered by {@link #run} instead. */
    static final Plugin INTERNAL = new MinecraftInternalPlugin();

    /** Code that runs once, unless the future is cancelled before. */
    private static final class Task<T> implements Runnable {

        final RegionFuture<T> future = new RegionFuture<>();
        private final Owner owner;
        private final Supplier<T> code;
        private final @Nullable CauseNode cause = Causes.capture();
        private final Registration registration;

        Task(final Owner owner, final Supplier<T> code) {
            this.owner = owner;
            this.code = Objects.requireNonNull(code, "code");
            this.registration = owner.register(() -> this.future.cancel(false));
        }

        @Override
        public void run() {
            if (this.future.isDone()) {
                this.registration.cancel();
                return;
            }
            final CauseNode previous = Causes.resume(this.cause);
            try {
                // dependent actions belong to the plugin as well
                this.owner.run(() -> {
                    final T result;
                    try {
                        result = this.code.get();
                    } catch (final Throwable thr) {
                        this.fail(thr);
                        return;
                    }
                    this.future.complete(result);
                });
            } finally {
                Causes.restore(previous);
                this.registration.cancel();
            }
        }

        private void fail(final Throwable thr) {
            if (this.future.getNumberOfDependents() == 0) {
                Owner.LOGGER.warn("A region task of {} generated an exception", this.owner, thr);
            }
            this.future.completeExceptionally(thr);
        }

        void removed() {
            final CauseNode previous = Causes.resume(this.cause);
            try {
                this.owner.run(() -> this.future.completeExceptionally(new CancellationException("The entity was removed or unloaded")));
            } finally {
                Causes.restore(previous);
                this.registration.cancel();
            }
        }
    }

    static ServerLevel level(final Location location) {
        return ((CraftWorld) Objects.requireNonNull(location.getWorld(), "The location has no world")).getHandle();
    }

    /** Register before submitting so disable can cancel the task, even while the scheduler is accepting it. */
    private static void submit(final Registration registration, final Runnable enqueue) {
        try {
            enqueue.run();
        } catch (final RuntimeException | Error failure) {
            try {
                registration.cancel();
            } catch (final RuntimeException | Error cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    @Override
    public <T> CompletableFuture<T> call(final Location location, final Supplier<T> code) {
        return this.call(level(location), location.getBlockX() >> 4, location.getBlockZ() >> 4, code);
    }

    <T> CompletableFuture<T> call(final ServerLevel level, final int chunkX, final int chunkZ, final Supplier<T> code) {
        final boolean local = TickThread.isTickThreadFor(level, chunkX, chunkZ);
        final Task<T> task = new Task<>(this.owner, code);
        if (local) {
            task.run();
        } else {
            submit(task.registration, () -> RegionizedServer.getInstance().taskQueue.queueTickTaskQueue(level, chunkX, chunkZ, task));
        }
        return task.future;
    }

    @Override
    public <T> CompletableFuture<T> callLater(final Location location, final long ticks, final Supplier<T> code) {
        final var world = Objects.requireNonNull(location.getWorld(), "World may not be null");
        final Task<T> task = new Task<>(this.owner, code);
        submit(task.registration, () -> Bukkit.getRegionScheduler().runDelayed(INTERNAL, world, location.getBlockX() >> 4,
            location.getBlockZ() >> 4, scheduled -> task.run(), Math.max(1L, ticks)));
        return task.future;
    }

    @Override
    public Registration repeat(final Location location, final long delay, final long period, final Runnable code) {
        final var world = Objects.requireNonNull(location.getWorld(), "World may not be null");
        return this.repeat(code, () -> { }, (run, retired) -> Bukkit.getRegionScheduler().runAtFixedRate(INTERNAL,
            world, location.getBlockX() >> 4, location.getBlockZ() >> 4, run, Math.max(1L, delay), Math.max(1L, period)));
    }

    @Override
    public <T> CompletableFuture<T> call(final Entity entity, final Supplier<T> code) {
        final net.minecraft.world.entity.Entity handle = ((CraftEntity) entity).getHandleRaw();
        if (!handle.isRemoved() && TickThread.isTickThreadFor(handle)) {
            final Task<T> task = new Task<>(this.owner, code);
            task.run();
            return task.future;
        }
        return this.callLater(entity, 1L, code);
    }

    @Override
    public <T> CompletableFuture<T> callLater(final Entity entity, final long ticks, final Supplier<T> code) {
        final var scheduler = ((CraftEntity) entity).taskScheduler;
        final Task<T> task = new Task<>(this.owner, code);
        submit(task.registration, () -> {
            if (!scheduler.schedule(handle -> task.run(), handle -> task.removed(), Math.max(1L, ticks))) {
                task.removed();
            }
        });
        return task.future;
    }

    @Override
    public Registration repeat(final Entity entity, final long delay, final long period, final Runnable code, final Runnable removed) {
        final var scheduler = entity.getScheduler();
        return this.repeat(code, removed, (run, retired) -> scheduler.runAtFixedRate(INTERNAL, run, retired,
            Math.max(1L, delay), Math.max(1L, period)));
    }

    private Registration repeat(final Runnable code, final Runnable removed,
                                final BiFunction<Consumer<ScheduledTask>, Runnable, @Nullable ScheduledTask> schedule) {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(removed, "removed");
        final AtomicReference<ScheduledTask> task = new AtomicReference<>();
        final Registration registration = this.owner.register(() -> cancel(task));
        final Runnable retired = () -> {
            registration.cancel();
            this.owner.run(removed);
        };
        submit(registration, () -> {
            final ScheduledTask scheduled = schedule.apply(ignored -> {
                if (task.get() != CANCELLED) {
                    this.owner.run(code);
                }
            }, retired);
            if (scheduled == null) {
                retired.run();
            } else {
                start(task, scheduled);
            }
        });
        return registration;
    }

    /** Marks a repeating task that was cancelled before it was scheduled. */
    private static final ScheduledTask CANCELLED = new ScheduledTask() {
        @Override
        public Plugin getOwningPlugin() {
            return INTERNAL;
        }

        @Override
        public boolean isRepeatingTask() {
            return true;
        }

        @Override
        public CancelledState cancel() {
            return CancelledState.CANCELLED_ALREADY;
        }

        @Override
        public ExecutionState getExecutionState() {
            return ExecutionState.CANCELLED;
        }
    };

    private static void start(final AtomicReference<ScheduledTask> reference, final ScheduledTask task) {
        if (!reference.compareAndSet(null, task)) {
            task.cancel();
        }
    }

    private static void cancel(final AtomicReference<ScheduledTask> reference) {
        final ScheduledTask task = reference.getAndSet(CANCELLED);
        if (task != null) {
            task.cancel();
        }
    }

    @Override
    public <T> CompletableFuture<T> callGlobal(final Supplier<T> code) {
        final Task<T> task = new Task<>(this.owner, code);
        if (RegionizedServer.isGlobalTickThread()) {
            task.run();
        } else {
            submit(task.registration, () -> RegionizedServer.getInstance().addTask(task));
        }
        return task.future;
    }
}
