package blast.impl;

import blast.api.ChunkAccess;
import blast.api.Registration;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkHolderManager;
import ca.spottedleaf.moonrise.patches.chunk_system.ticket.ChunkSystemTicketType;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.craftbukkit.CraftWorld;
import org.jspecify.annotations.Nullable;

record Chunks(Owner owner) implements ChunkAccess {

    /** Keeps chunks loaded without ticking them. */
    private static final TicketType HOLD = ChunkSystemTicketType.create("blast:chunk_access", Long::compareTo, 0L, TicketType.FLAG_LOADING);
    private static final AtomicLong IDS = new AtomicLong();

    private static ca.spottedleaf.concurrentutil.util.Priority priority(final Priority priority) {
        return switch (priority) {
            case LOW -> ca.spottedleaf.concurrentutil.util.Priority.LOW;
            case NORMAL -> ca.spottedleaf.concurrentutil.util.Priority.NORMAL;
            case HIGH -> ca.spottedleaf.concurrentutil.util.Priority.HIGH;
            case URGENT -> ca.spottedleaf.concurrentutil.util.Priority.HIGHEST;
        };
    }

    @Override
    public CompletableFuture<ChunkAccess.Chunks> load(final Location center, final int radius, final Priority priority) {
        if (radius < 0) {
            throw new IllegalArgumentException("Negative radius: " + radius);
        }
        final Position middle = Position.of(center);
        final List<Position> positions = new ArrayList<>();
        for (int x = -radius; x <= radius; ++x) {
            for (int z = -radius; z <= radius; ++z) {
                positions.add(new Position(middle.x() + x, middle.z() + z));
            }
        }
        positions.sort(Comparator.comparingLong(pos -> {
            final long x = pos.x() - middle.x();
            final long z = pos.z() - middle.z();
            return x * x + z * z;
        }));
        return this.load(Tasks.level(center).getWorld(), positions, priority);
    }

    @Override
    public CompletableFuture<ChunkAccess.Chunks> load(final World world, final Collection<Position> positions, final Priority priority) {
        final Held held = new Held(this.owner, ((CraftWorld) world).getHandle());
        try {
            held.acquire(positions);
            return this.schedule(held, priority);
        } catch (final RuntimeException | Error failure) {
            try {
                if (held.registration == null) {
                    held.release();
                } else {
                    held.close();
                }
            } catch (final RuntimeException | Error cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    private CompletableFuture<ChunkAccess.Chunks> schedule(final Held held, final Priority priority) {
        final RegionFuture<ChunkAccess.Chunks> future = new RegionFuture<>() {
            @Override
            public boolean cancel(final boolean mayInterruptIfRunning) {
                final boolean cancelled = super.cancel(mayInterruptIfRunning);
                if (cancelled) {
                    held.close();
                }
                return cancelled;
            }
        };
        held.loading = future;
        held.registration = this.owner.register(held::release);
        if (held.positions.isEmpty()) {
            future.complete(held);
            return future;
        }
        final CauseNode cause = Causes.capture();
        final AtomicInteger remaining = new AtomicInteger(held.positions.size());
        final var scheduler = held.level.moonrise$getChunkTaskScheduler();
        for (final Position pos : held.positions) {
            if (future.isDone()) {
                break;
            }
            scheduler.scheduleChunkLoad(pos.x(), pos.z(), ChunkStatus.FULL, true, priority(priority), chunk -> {
                if (remaining.decrementAndGet() == 0 && !future.isDone()) {
                    final CauseNode previous = Causes.resume(cause);
                    try {
                        this.owner.run(() -> future.complete(held));
                    } finally {
                        Causes.restore(previous);
                    }
                }
            });
        }
        return future;
    }

    private static final class Held implements ChunkAccess.Chunks {

        private final Owner owner;
        private final ServerLevel level;
        // Only mutated before publication to Owner.register.
        private final Set<Position> positions = new LinkedHashSet<>();
        private final Long id = IDS.incrementAndGet();
        private final AtomicBoolean closed = new AtomicBoolean();
        private final Set<CompletableFuture<?>> running = ConcurrentHashMap.newKeySet();
        private volatile @Nullable CompletableFuture<ChunkAccess.Chunks> loading;
        private volatile @Nullable Registration registration;

        Held(final Owner owner, final ServerLevel level) {
            owner.checkEnabled();
            this.owner = owner;
            this.level = level;
        }

        void acquire(final Collection<Position> positions) {
            final var manager = this.level.moonrise$getChunkTaskScheduler().chunkHolderManager;
            for (final Position pos : positions) {
                final int x = pos.x(), z = pos.z();
                // Insertion can throw after updating the ticket set. Roll back by this request's unique id.
                if (this.positions.add(pos)) {
                    manager.addTicketAtLevel(HOLD, x, z, ChunkHolderManager.FULL_LOADED_TICKET_LEVEL, this.id);
                }
            }
        }

        @Override
        public World world() {
            return this.level.getWorld();
        }

        @Override
        public Collection<Position> positions() {
            return List.copyOf(this.positions);
        }

        @Override
        public CompletableFuture<Void> forEach(final Consumer<Chunk> code) {
            if (this.closed.get()) {
                throw new IllegalStateException("The chunks were released already");
            }
            final Tasks tasks = new Tasks(this.owner);
            final List<CompletableFuture<?>> futures = new ArrayList<>();
            for (final Position pos : this.positions) {
                final CompletableFuture<?> future = tasks.call(this.level, pos.x(), pos.z(), () -> {
                    code.accept(this.level.getWorld().getChunkAt(pos.x(), pos.z()));
                    return null;
                });
                if (!future.isDone()) {
                    this.running.add(future);
                    future.whenComplete((result, error) -> this.running.remove(future));
                }
                futures.add(future);
            }
            if (this.closed.get()) {
                this.running.forEach(future -> future.cancel(false));
            }
            final RegionFuture<Void> result = new RegionFuture<>();
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).whenComplete((done, error) -> {
                if (error == null) {
                    result.complete(null);
                } else {
                    result.completeExceptionally(error instanceof final java.util.concurrent.CompletionException ex && ex.getCause() != null ? ex.getCause() : error);
                }
            });
            return result;
        }

        @Override
        public boolean isClosed() {
            return this.closed.get();
        }

        @Override
        public void close() {
            final Registration registration = this.registration;
            if (registration != null) {
                registration.cancel();
            }
        }

        private void release() {
            // Resolve cancellation against the final load callback before publishing the closed state.
            final CompletableFuture<?> loading = this.loading;
            if (loading != null) {
                loading.cancel(false);
            }
            if (!this.closed.compareAndSet(false, true)) {
                return;
            }
            this.running.forEach(future -> future.cancel(false));
            for (final Position pos : this.positions) {
                this.level.moonrise$getChunkTaskScheduler().chunkHolderManager
                    .removeTicketAtLevel(HOLD, pos.x(), pos.z(), ChunkHolderManager.FULL_LOADED_TICKET_LEVEL, this.id);
            }
        }
    }
}
