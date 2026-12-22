package blast.impl;

import blast.api.BlockBatch;
import blast.api.ChunkAccess;
import io.papermc.paper.threadedregions.RegionizedServer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.craftbukkit.block.CraftBlock;
import org.bukkit.craftbukkit.block.data.CraftBlockData;
import org.jspecify.annotations.Nullable;

final class BlockBatches implements BlockBatch {

    /** Chunks that are loaded or changed at the same time. */
    private static final int PARALLEL_CHUNKS = 16;

    /** The time that all batches used in the current tick of a region. */
    private static final class Budget {
        long tick;
        long used;
    }

    private static final RegionValue<Budget> BUDGETS = new RegionValue<>(Budget::new, (into, from) -> into, from -> new Budget());

    /** Changes a box that is inside of one chunk. */
    private record Box(int x1, int y1, int z1, int x2, int y2, int z2, BlockState state, @Nullable CompoundTag content) {

        long size() {
            return (long) (this.x2 - this.x1 + 1) * (this.y2 - this.y1 + 1) * (this.z2 - this.z1 + 1);
        }
    }

    private final Owner owner;
    private final ServerLevel level;
    private final Map<ChunkAccess.Position, List<Box>> chunks = new LinkedHashMap<>();
    private long limit = 5_000_000L;
    private boolean physics;
    private boolean undoable;

    BlockBatches(final Owner owner, final ServerLevel level) {
        this.owner = owner;
        this.level = level;
    }

    @Override
    public BlockBatch set(final int x, final int y, final int z, final BlockData block) {
        return this.fill(x, y, z, x, y, z, block);
    }

    @Override
    public BlockBatch fill(final int x1, final int y1, final int z1, final int x2, final int y2, final int z2, final BlockData block) {
        final BlockState state = ((CraftBlockData) block).getState();
        final int minX = Math.min(x1, x2), maxX = Math.max(x1, x2), minZ = Math.min(z1, z2), maxZ = Math.max(z1, z2);
        final int minY = Math.max(Math.min(y1, y2), this.level.getMinY()), maxY = Math.min(Math.max(y1, y2), this.level.getMaxY());
        if (minY > maxY) {
            return this; // outside of the world
        }
        for (int chunkX = minX >> 4; chunkX <= maxX >> 4; ++chunkX) {
            for (int chunkZ = minZ >> 4; chunkZ <= maxZ >> 4; ++chunkZ) {
                this.chunks.computeIfAbsent(new ChunkAccess.Position(chunkX, chunkZ), key -> new ArrayList<>()).add(new Box(
                    Math.max(minX, chunkX << 4), minY, Math.max(minZ, chunkZ << 4),
                    Math.min(maxX, (chunkX << 4) + 15), maxY, Math.min(maxZ, (chunkZ << 4) + 15), state, null
                ));
            }
        }
        return this;
    }

    @Override
    public BlockBatch limit(final Duration perTick) {
        if (perTick.isNegative() || perTick.isZero()) {
            throw new IllegalArgumentException("The time has to be positive");
        }
        this.limit = perTick.toNanos();
        return this;
    }

    @Override
    public BlockBatch physics(final boolean physics) {
        this.physics = physics;
        return this;
    }

    @Override
    public BlockBatch undoable() {
        this.undoable = true;
        return this;
    }

    @Override
    public Run start() {
        this.owner.checkEnabled();
        final Map<ChunkAccess.Position, List<Box>> copy = new LinkedHashMap<>();
        this.chunks.forEach((pos, boxes) -> copy.put(pos, List.copyOf(boxes)));
        return new Work(this.owner, this.level, copy, this.limit, this.physics, this.undoable).begin();
    }

    private static final class Work implements Run {

        private final Owner owner;
        private final ServerLevel level;
        private final long limit;
        private final boolean physics;
        private final @Nullable Map<ChunkAccess.Position, List<Box>> old;
        private final Queue<Map.Entry<ChunkAccess.Position, List<Box>>> waiting;
        private final RegionFuture<Result> result = new RegionFuture<>();
        private final AtomicLong done = new AtomicLong();
        private final AtomicLong changed = new AtomicLong();
        private final AtomicInteger workers = new AtomicInteger(1);
        private final @Nullable CauseNode cause;
        private final long total;
        private volatile boolean cancelled;
        private volatile @Nullable Throwable failure;
        private boolean undone;

        Work(final Owner owner, final ServerLevel level, final Map<ChunkAccess.Position, List<Box>> chunks, final long limit, final boolean physics, final boolean undoable) {
            this.owner = owner;
            this.level = level;
            this.limit = limit;
            this.physics = physics;
            this.old = undoable ? new java.util.concurrent.ConcurrentHashMap<>() : null;
            this.waiting = new ConcurrentLinkedQueue<>(chunks.entrySet());
            this.total = chunks.values().stream().flatMap(List::stream).mapToLong(Box::size).sum();
            final CauseNode previous = Causes.enter(owner.gate);
            this.cause = Causes.capture();
            Causes.restore(previous);
        }

        Work begin() {
            final var registration = this.owner.register(this::cancel);
            this.result.whenComplete((result, error) -> registration.cancel());
            for (int i = 0; i < PARALLEL_CHUNKS; ++i) {
                this.workers.incrementAndGet();
                this.next();
            }
            this.finish();
            return this;
        }

        /** The last worker completes the result. */
        private void finish() {
            if (this.workers.decrementAndGet() != 0) {
                return;
            }
            final Throwable failure = this.failure;
            if (failure != null) {
                this.result.completeExceptionally(failure);
                return;
            }
            this.owner.run(() -> this.result.complete(new Result(this.changed.get(), this.cancelled)));
        }

        private void fail(final Throwable thr) {
            this.failure = thr;
            this.cancelled = true;
            this.finish();
        }

        private void next() {
            final var chunk = this.cancelled ? null : this.waiting.poll();
            if (chunk == null) {
                this.finish();
                return;
            }
            final CompletableFuture<ChunkAccess.Chunks> loading;
            try {
                loading = new Chunks(this.owner).load(this.level.getWorld(), List.of(chunk.getKey()), ChunkAccess.Priority.NORMAL);
            } catch (final IllegalStateException disabled) {
                this.cancelled = true;
                this.finish();
                return;
            }
            loading.whenComplete((loaded, error) -> {
                if (error != null) {
                    if (error instanceof java.util.concurrent.CancellationException) {
                        this.cancelled = true;
                        this.finish();
                    } else {
                        this.fail(error);
                    }
                    return;
                }
                this.schedule(new Step(chunk.getKey(), chunk.getValue().iterator(), loaded));
            });
        }

        private void schedule(final Step step) {
            RegionizedServer.getInstance().taskQueue.queueTickTaskQueue(this.level, step.pos.x(), step.pos.z(), step);
        }

        /** Changes the blocks of one chunk, during as many ticks as necessary. */
        private final class Step implements Runnable {

            private final ChunkAccess.Position pos;
            private final Iterator<Box> boxes;
            private final ChunkAccess.Chunks loaded;
            private final List<Box> previous = new ArrayList<>();
            private final BlockPos.MutableBlockPos block = new BlockPos.MutableBlockPos();
            private @Nullable Box box;
            private int x;
            private int y;
            private int z;

            Step(final ChunkAccess.Position pos, final Iterator<Box> boxes, final ChunkAccess.Chunks loaded) {
                this.pos = pos;
                this.boxes = boxes;
                this.loaded = loaded;
            }

            @Override
            public void run() {
                final Budget budget = BUDGETS.get();
                final long tick = RegionizedServer.getCurrentTick();
                if (budget.tick != tick) {
                    budget.tick = tick;
                    budget.used = 0L;
                }
                final CauseNode before = Causes.resume(Work.this.cause);
                final long start = System.nanoTime();
                boolean more;
                try {
                    more = this.work(start + Work.this.limit - budget.used);
                } catch (final Throwable thr) {
                    this.end();
                    Work.this.fail(thr);
                    return;
                } finally {
                    budget.used += System.nanoTime() - start;
                    Causes.restore(before);
                }
                if (more) {
                    // tasks for the current tick would run at once
                    org.bukkit.Bukkit.getRegionScheduler().runDelayed(Tasks.INTERNAL, Work.this.level.getWorld(), this.pos.x(), this.pos.z(), task -> this.run(), 1L);
                } else {
                    this.end();
                    Work.this.next();
                }
            }

            private void end() {
                if (Work.this.old != null && !this.previous.isEmpty()) {
                    Work.this.old.put(this.pos, this.previous.reversed());
                }
                this.loaded.close();
            }

            /** @return whether something is left */
            private boolean work(final long end) {
                int count = 0;
                while (!Work.this.cancelled) {
                    if (this.box == null) {
                        if (!this.boxes.hasNext()) {
                            return false;
                        }
                        this.box = this.boxes.next();
                        this.x = this.box.x1;
                        this.y = this.box.y1;
                        this.z = this.box.z1;
                    }
                    if ((count++ & 15) == 0 && System.nanoTime() - end >= 0L) {
                        return true;
                    }
                    this.change(this.box, this.block.set(this.x, this.y, this.z));
                    Work.this.done.incrementAndGet();
                    if (++this.x > this.box.x2) {
                        this.x = this.box.x1;
                        if (++this.z > this.box.z2) {
                            this.z = this.box.z1;
                            if (++this.y > this.box.y2) {
                                this.box = null;
                            }
                        }
                    }
                }
                return false;
            }

            private void change(final Box box, final BlockPos at) {
                final ServerLevel level = Work.this.level;
                final BlockState state = level.getBlockState(at);
                final BlockEntity entity = state.hasBlockEntity() ? level.getBlockEntity(at) : null;
                if (state == box.state && entity == null && box.content == null) {
                    return;
                }
                final BlockPos pos = at.immutable();
                if (Work.this.old != null) {
                    this.previous.add(new Box(pos.getX(), pos.getY(), pos.getZ(), pos.getX(), pos.getY(), pos.getZ(), state,
                        entity == null ? null : entity.saveWithFullMetadata(level.registryAccess())));
                }
                if (entity != null) {
                    level.removeBlockEntity(pos); // so that the content is not dropped
                }
                CraftBlock.setBlockState(level, pos, box.state, Work.this.physics);
                if (box.content != null) {
                    final BlockEntity content = BlockEntity.loadStatic(pos, box.state, box.content, level.registryAccess());
                    if (content != null) {
                        level.setBlockEntity(content);
                        level.sendBlockUpdated(pos, box.state, box.state, 2);
                    }
                } else if (box.state.hasBlockEntity() && level.getBlockEntity(pos) == null
                    && box.state.getBlock() instanceof final net.minecraft.world.level.block.EntityBlock block) {
                    final BlockEntity created = block.newBlockEntity(pos, box.state); // the same block was there before
                    if (created != null) {
                        level.setBlockEntity(created);
                    }
                }
                Work.this.changed.incrementAndGet();
            }
        }

        @Override
        public CompletableFuture<Result> result() {
            return this.result;
        }

        @Override
        public long done() {
            return this.done.get();
        }

        @Override
        public long total() {
            return this.total;
        }

        @Override
        public void cancel() {
            this.cancelled = true;
        }

        @Override
        public synchronized Run undo() {
            this.owner.checkEnabled();
            if (this.old == null) {
                throw new IllegalStateException("The batch was started without undoable()");
            }
            if (this.workers.get() != 0) {
                throw new IllegalStateException("The batch is still running");
            }
            if (this.undone) {
                throw new IllegalStateException("The batch was undone already");
            }
            this.undone = true;
            return new Work(this.owner, this.level, this.old, this.limit, false, false).begin();
        }
    }
}
