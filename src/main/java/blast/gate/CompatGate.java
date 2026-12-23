package blast.gate;

import ca.spottedleaf.moonrise.common.util.CoordinateUtils;
import ca.spottedleaf.moonrise.common.util.TickThread;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkHolderManager;
import io.papermc.paper.threadedregions.RegionizedServer;
import io.papermc.paper.threadedregions.RegionizedWorldData;
import io.papermc.paper.threadedregions.ThreadedRegionizer.ThreadedRegion;
import io.papermc.paper.threadedregions.TickRegionScheduler;
import io.papermc.paper.threadedregions.TickRegions.TickRegionData;
import io.papermc.paper.threadedregions.TickRegions.TickRegionSectionData;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jspecify.annotations.Nullable;

/**
 * Runs code that does not know about regions.
 *
 * <p>All such code runs under one server wide, reentrant lock, so it never runs concurrently with itself. While a
 * thread holds the lock it may also touch regions it does not tick: the region is borrowed, which means that the
 * holder waits until the region is between two ticks, or until its thread is itself waiting for the gate, and then
 * keeps it from ticking until the gate is released. Regions that are not touched keep ticking.</p>
 *
 * <p>Only the holder of the lock borrows regions, and a thread waiting for the lock gives up its own region, so
 * two threads can never wait for each other's region.</p>
 */
public final class CompatGate {

    private static final Logger LOGGER = LogManager.getLogger("Blast");

    private static final AtomicLong TICKET_IDS = new AtomicLong();

    private static final long WARN_AFTER = TimeUnit.SECONDS.toNanos(5L);
    private static final long FAIL_AFTER = TimeUnit.SECONDS.toNanos(30L);

    private static final long STUCK_CHECK_INTERVAL = TimeUnit.MILLISECONDS.toNanos(500L);
    private static final long GIVE_UP_AFTER = TimeUnit.SECONDS.toNanos(60L);

    private static final ReentrantLock LOCK = new ReentrantLock(true);
    private static volatile @Nullable Thread holder;

    /** Guards the fields below. */
    private static final Object MONITOR = new Object();
    /** Regions whose thread is waiting for the gate in the middle of a tick. */
    private static final Map<ThreadedRegion<?, ?>, Thread> PARKED = new IdentityHashMap<>();
    /** Regions that the holder keeps from ticking. */
    private static final List<ThreadedRegion<TickRegionData, TickRegionSectionData>> BORROWED = new ArrayList<>();
    /** The ones among them that wait to be merged into other regions held by the same thread. */
    private static final List<ThreadedRegion<TickRegionData, TickRegionSectionData>> TRANSIENT = new ArrayList<>();
    /** Block changes that the waiting thread of a borrowed region was recording. */
    private static final Map<ThreadedRegion<?, ?>, RegionizedWorldData.Captures> CAPTURES = new IdentityHashMap<>();
    private static boolean globalTicking;
    private static boolean globalParked;
    private static boolean globalBorrowed;
    /** The region or global tick that the holder is waiting for must not start another tick first. */
    private static volatile @Nullable ThreadedRegion<TickRegionData, TickRegionSectionData> wanted;
    private static volatile boolean globalWanted;

    // only accessed by the holder
    private static final ArrayDeque<Frame> FRAMES = new ArrayDeque<>();
    private static final List<GateTicket> TICKETS = new ArrayList<>();
    private static @Nullable ThreadedRegion<TickRegionData, TickRegionSectionData> home;
    private static boolean homeGlobal;
    /** Whether the gate is kept until the end of the tick of an entity that left the region, see {@link #follow}. */
    private static boolean following;
    // context of a holder that is not a region thread
    private static volatile @Nullable ThreadedRegion<TickRegionData, TickRegionSectionData> foreignRegion;
    private static volatile @Nullable RegionizedWorldData foreignData;

    /** Separate because Mixins of mods use this class before the registries, which ticket types need, exist. */
    private static final class Tickets {
        /** Keeps chunks touched by the gate holder loaded until the gate is released. */
        static final TicketType GATE = ca.spottedleaf.moonrise.patches.chunk_system.ticket.ChunkSystemTicketType.create("blast_gate", Long::compareTo);
    }

    private record Frame(GateOwner owner, @Nullable ThreadedRegion<TickRegionData, TickRegionSectionData> region, long start, long[] nested) {}

    private record GateTicket(ServerLevel world, long chunk, Long id) {}

    private CompatGate() {}

    public static boolean isHeld() {
        return LOCK.isHeldByCurrentThread();
    }

    // ------------------------------------------------------------------ gate

    /** Enters the gate, waiting as long as it takes. Must be paired with {@link #exit()}. */
    public static void enter(final GateOwner owner) {
        if (!enter(owner, Long.MAX_VALUE)) {
            throw new IllegalStateException("Interrupted while waiting for the compatibility gate");
        }
    }

    /**
     * Enters the gate unless its holder seems to be waiting for the current thread, for example for a lock that the
     * current thread holds. That is assumed when the holder has been waiting at the same place for the given time.
     * A holder that is merely slow is waited for.
     *
     * @return whether the gate is now held and {@link #exit()} has to be called
     */
    public static boolean enterUnlessStuck(final GateOwner owner, final long stuckSeconds) {
        return enter(owner, TimeUnit.SECONDS.toNanos(stuckSeconds));
    }

    private static boolean enter(final GateOwner owner, final long stuckNanos) {
        if (LOCK.isHeldByCurrentThread()) {
            LOCK.lock();
        } else if (!LOCK.tryLock()) {
            final long start = System.nanoTime();
            final boolean entered = park(stuckNanos);
            owner.waited(System.nanoTime() - start);
            if (!entered) {
                return false;
            }
        }
        if (LOCK.getHoldCount() == 1) {
            holder = Thread.currentThread();
            home = TickRegionScheduler.getCurrentRegion();
            homeGlobal = RegionizedServer.isGlobalTickThread();
        }
        FRAMES.push(new Frame(owner, TickRegionScheduler.getCurrentRegion(), System.nanoTime(), new long[1]));
        return true;
    }

    public static void exit() {
        if (!LOCK.isHeldByCurrentThread()) {
            throw new IllegalMonitorStateException("Not holding the compatibility gate");
        }
        boolean keep = false;
        try {
            final Frame frame = FRAMES.pop();
            final long time = System.nanoTime() - frame.start;
            frame.owner.held(time - frame.nested[0]);
            if (!FRAMES.isEmpty()) {
                FRAMES.peek().nested[0] += time;
            }
            setContext(frame.region);
            keep = LOCK.getHoldCount() == 1 && keepForFollowed(frame.owner);
        } finally {
            if (keep) {
                following = true;
            } else if (LOCK.getHoldCount() == 1) {
                following = false;
                try {
                    release();
                } finally {
                    home = null;
                    homeGlobal = false;
                    holder = null;
                    LOCK.unlock();
                }
            } else {
                LOCK.unlock();
            }
        }
    }

    /**
     * Has to be called before ticking an entity or handling the packets of a player, and {@link #unfollow} afterwards.
     * While the thread waits for the gate or runs a listener, the entity may be teleported to another region or world.
     * The code that ticks it does not know that and continues, as it does in Vanilla. So the gate is kept until it is
     * done, together with the new region of the entity.
     *
     * @return the value for {@link #unfollow}
     */
    public static @Nullable Entity follow(final @Nullable Entity entity) {
        blast.impl.Causes.follow(entity);
        return TickRegionScheduler.setFollowedEntity(entity);
    }

    public static void unfollow(final @Nullable Entity previous) {
        TickRegionScheduler.setFollowedEntity(previous);
        blast.impl.Causes.follow(previous);
        if (LOCK.isHeldByCurrentThread() && following) {
            following = false;
            exit();
            if (LOCK.isHeldByCurrentThread()) {
                setContext(home);
            }
        }
    }

    private static boolean keepForFollowed(final GateOwner owner) {
        final Entity entity = home == null ? null : TickRegionScheduler.getFollowedEntity();
        if (entity == null || entity.isRemoved() || entity.hasNullCallback() || !(entity.level() instanceof ServerLevel world)) {
            return false;
        }
        final var chunk = entity.chunkPosition();
        if (world == home.regioniser.world && world.regioniser.getRegionAtUnsynchronised(chunk.x(), chunk.z()) == home) {
            return false;
        }
        FRAMES.push(new Frame(owner, home, System.nanoTime(), new long[1]));
        boolean claimed = false;
        try {
            claimed = claim(entity);
            setContext(home);
        } finally {
            if (!claimed) {
                FRAMES.pop();
            }
        }
        return claimed;
    }

    public static void run(final GateOwner owner, final Runnable run) {
        if (owner.parallel()) {
            run.run();
            return;
        }
        enter(owner);
        try {
            run.run();
        } finally {
            exit();
        }
    }

    /**
     * Enters the gate if the class belongs to a plugin or mod that needs it. Other threads, for example those that
     * generate chunks, never wait for the gate, because its holder may be waiting for them.
     *
     * @return the value for {@link #end(boolean)}
     */
    public static boolean begin(final Class<?> type) {
        final GateOwner owner = GateOwners.of(type);
        if (owner.parallel() || !TickThread.isTickThread()) {
            return false;
        }
        enter(owner);
        return true;
    }

    public static void end(final boolean entered) {
        if (entered) {
            exit();
        }
    }

    /** The code that the holder of the gate is currently running, for diagnostics. */
    public static @Nullable GateOwner currentOwner() {
        final Frame frame = LOCK.isHeldByCurrentThread() ? FRAMES.peek() : null;
        return frame == null ? null : frame.owner;
    }

    private static boolean park(final long stuckNanos) {
        final ThreadedRegion<TickRegionData, TickRegionSectionData> region = TickRegionScheduler.getCurrentRegion();
        final boolean global = RegionizedServer.isGlobalTickThread();
        synchronized (MONITOR) {
            if (region != null) {
                PARKED.put(region, Thread.currentThread());
            }
            globalParked |= global;
            MONITOR.notifyAll();
        }
        boolean locked = false;
        try {
            if (stuckNanos == Long.MAX_VALUE) {
                LOCK.lock();
                locked = true;
            } else {
                try {
                    locked = tryLockUnlessStuck(stuckNanos);
                } catch (final InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
            return locked;
        } finally {
            synchronized (MONITOR) {
                // without the lock, the holder may still be using the region
                while (!locked && (region != null && BORROWED.contains(region) || global && globalBorrowed)) {
                    waitForChange(10L);
                }
                if (region != null) {
                    PARKED.remove(region);
                }
                if (global) {
                    globalParked = false;
                }
            }
        }
    }

    private static boolean tryLockUnlessStuck(final long stuckNanos) throws InterruptedException {
        final long start = System.nanoTime();
        long since = start;
        Thread last = null;
        StackTraceElement[] lastTrace = null;
        while (!LOCK.tryLock(STUCK_CHECK_INTERVAL, TimeUnit.NANOSECONDS)) {
            final long now = System.nanoTime();
            if (now - start > GIVE_UP_AFTER) {
                return false;
            }
            final Thread current = holder;
            final Thread.State state = current == null ? null : current.getState();
            if (state != Thread.State.WAITING && state != Thread.State.BLOCKED) { // a timed wait ends by itself
                last = null;
                continue;
            }
            final StackTraceElement[] trace = current.getStackTrace();
            if (current != last || !java.util.Arrays.equals(trace, lastTrace)) {
                last = current;
                lastTrace = trace;
                since = now;
            } else if (now - since > stuckNanos) {
                return false;
            }
        }
        return true;
    }

    private static void release() {
        for (final GateTicket ticket : TICKETS) {
            ticket.world.moonrise$getChunkTaskScheduler().chunkHolderManager.removeTicketAtLevel(
                Tickets.GATE, ticket.chunk, ChunkHolderManager.MAX_TICKET_LEVEL, ticket.id
            );
        }
        TICKETS.clear();

        synchronized (MONITOR) {
            if (BORROWED.isEmpty() && !globalBorrowed) {
                return;
            }
            CAPTURES.forEach((region, captures) -> captures.restore());
            CAPTURES.clear();
            // before the regions that they are merged into
            while (!TRANSIENT.isEmpty()) {
                final var regioniser = TRANSIENT.getFirst().regioniser;
                final List<ThreadedRegion<TickRegionData, TickRegionSectionData>> sameWorld = new ArrayList<>(TRANSIENT);
                sameWorld.removeIf(region -> region.regioniser != regioniser);
                TRANSIENT.removeAll(sameWorld);
                BORROWED.removeAll(sameWorld);
                regioniser.releaseTransient(sameWorld);
            }
            for (final ThreadedRegion<TickRegionData, TickRegionSectionData> region : BORROWED) {
                if (!PARKED.containsKey(region)) { // otherwise it belongs to the waiting thread
                    region.markNotTicking();
                }
            }
            BORROWED.clear();
            globalBorrowed = false;
            MONITOR.notifyAll();
        }
    }

    // ------------------------------------------------------------------ ownership

    /**
     * Makes the current thread the owner of the region at the given chunk if it holds the gate.
     *
     * @param create whether to create a region when nothing is loaded around the chunk
     */
    public static boolean own(final ServerLevel world, final int chunkX, final int chunkZ, final boolean create) {
        if (!LOCK.isHeldByCurrentThread()) {
            return false;
        }
        // the region may be unloaded while waiting for it
        for (int i = 0; i < 100; ++i) {
            ThreadedRegion<TickRegionData, TickRegionSectionData> region = world.regioniser.getRegionAtSynchronised(chunkX, chunkZ);
            if (region == null) {
                if (!create) {
                    return false;
                }
                addTicket(world, chunkX, chunkZ);
            } else if (region == TickRegionScheduler.getCurrentRegion()) {
                return true;
            }
            region = borrow(world, chunkX, chunkZ);
            if (region != null) {
                setContext(region);
                return true;
            }
        }
        return false;
    }

    /**
     * Makes the current thread the owner of all regions in the area if it holds the gate. Afterwards it works on the
     * region in the middle of the area, or on the only one if that is empty.
     */
    public static boolean own(final ServerLevel world, final int fromChunkX, final int fromChunkZ, final int toChunkX, final int toChunkZ) {
        if (!LOCK.isHeldByCurrentThread()) {
            return false;
        }
        final int shift = world.regioniser.sectionChunkShift;
        boolean any = false;
        for (int z = fromChunkZ >> shift; z <= toChunkZ >> shift; ++z) {
            for (int x = fromChunkX >> shift; x <= toChunkX >> shift; ++x) {
                any |= own(world, x << shift, z << shift, false);
            }
        }
        final boolean middle = own(world, (fromChunkX + toChunkX) >> 1, (fromChunkZ + toChunkZ) >> 1, false);
        return any || middle;
    }

    /** Called when a thread check fails. Returns whether the current thread may continue after all. */
    public static boolean claim(final Level world, final int chunkX, final int chunkZ) {
        return (LOCK.isHeldByCurrentThread() || escalate()) && own((ServerLevel)world, chunkX, chunkZ, true);
    }

    public static boolean claim(final Level world, final int fromChunkX, final int fromChunkZ, final int toChunkX, final int toChunkZ) {
        // chunks that are not loaded have no owner
        return (LOCK.isHeldByCurrentThread() || escalate())
            && (own((ServerLevel)world, fromChunkX, fromChunkZ, toChunkX, toChunkZ)
            || own((ServerLevel)world, (fromChunkX + toChunkX) >> 1, (fromChunkZ + toChunkZ) >> 1, true));
    }

    public static boolean claim(final Entity entity) {
        if (!LOCK.isHeldByCurrentThread() && !escalate()) {
            return false;
        }
        if (!(entity.level() instanceof ServerLevel)) {
            return false;
        }
        // the entity may move to another region while waiting for its region
        for (int i = 0; i < 100; ++i) {
            final ServerLevel world = (ServerLevel)entity.level();
            final var chunk = entity.chunkPosition();
            if (own(world, chunk.x(), chunk.z(), false) && TickThread.isTickThreadFor(entity)) {
                return true;
            }
            if (entity.hasNullCallback()) {
                return true; // not in a world, for example while a player logs in or an entity is teleported
            }
            Thread.onSpinWait();
        }
        return false;
    }

    /**
     * Enters the gate for the rest of the current tick, for code of a plugin or mod that reached another region without
     * having entered the gate, for example from a method that a Mixin added to Minecraft.
     */
    public static boolean escalate() {
        if (!TickRegionScheduler.isTicking()) {
            return false;
        }
        final GateOwner owner = GateOwners.caller();
        if (owner == null || owner.parallel()) {
            return false;
        }
        owner.escalations.increment();
        enter(owner);
        return true;
    }

    /** Leaves the gate if the tick entered it through {@link #escalate()}. */
    public static void endTick() {
        while (LOCK.isHeldByCurrentThread()) {
            exit();
        }
    }

    /**
     * Borrows the region at the chunk like {@link #own(ServerLevel, int, int, boolean)}, but keeps working on the current
     * region. For code that reads the world without checking the thread first.
     */
    public static void touch(final ServerLevel world, final int chunkX, final int chunkZ) {
        if (LOCK.isHeldByCurrentThread() && world.regioniser.getRegionAtUnsynchronised(chunkX, chunkZ) != TickRegionScheduler.getCurrentRegion()) {
            borrow(world, chunkX, chunkZ);
        }
    }

    /** Selects any region of the world, for code that uses region data without naming a position. */
    public static @Nullable RegionizedWorldData anyData(final ServerLevel world) {
        if (!LOCK.isHeldByCurrentThread()) {
            return null;
        }
        final ThreadedRegion<TickRegionData, TickRegionSectionData>[] found = new ThreadedRegion[1];
        if (home != null && home.regioniser.world == world) {
            found[0] = home;
        } else {
            synchronized (MONITOR) {
                for (final ThreadedRegion<TickRegionData, TickRegionSectionData> region : BORROWED) {
                    if (region.regioniser.world == world) {
                        found[0] = region;
                    }
                }
            }
            if (found[0] == null) {
                world.regioniser.computeForAllRegionsUnsynchronised(region -> found[0] = region);
            }
        }
        final var center = found[0] == null ? null : found[0].getCenterChunk();
        if (center == null) {
            final var spawn = world.getRespawnData().pos();
            own(world, spawn.getX() >> 4, spawn.getZ() >> 4, true);
        } else if (found[0] == home) {
            setContext(home);
        } else {
            own(world, center.x(), center.z(), true);
        }
        return TickRegionScheduler.getCurrentRegionizedWorldData();
    }

    /** Makes the current thread the owner of the global tick if it may use the gate. */
    public static boolean claimGlobal() {
        if (!LOCK.isHeldByCurrentThread() && !escalate()) {
            return false;
        }
        if (homeGlobal) {
            return true;
        }
        synchronized (MONITOR) {
            if (globalBorrowed) {
                return true;
            }
            final long start = System.nanoTime();
            boolean warned = false;
            globalWanted = true;
            try {
                while (globalTicking && !globalParked) {
                    warned = checkWait(start, warned, "the global tick", null);
                    waitForChange(50L);
                }
                globalBorrowed = true;
            } finally {
                globalWanted = false;
                MONITOR.notifyAll();
            }
        }
        FRAMES.peek().owner.borrowed(0L);
        return true;
    }

    /** Makes sure that the current thread may work on the entity, by borrowing its region if necessary. */
    public static void require(final Entity entity, final String message) {
        if (!TickThread.isTickThreadFor(entity) && !claim(entity)) {
            throw new UnsupportedOperationException(message);
        }
    }

    /** Borrows all regions of the world that intersect the box, or all of its regions, if the current thread holds the gate. */
    public static void ownRegions(final ServerLevel world, final @Nullable AABB box) {
        if (!LOCK.isHeldByCurrentThread()) {
            return;
        }
        final ThreadedRegion<TickRegionData, TickRegionSectionData> current = TickRegionScheduler.getCurrentRegion();
        final int shift = world.regioniser.sectionChunkShift;
        final var sections = new it.unimi.dsi.fastutil.longs.LongArrayList();
        world.regioniser.computeForAllRegions(region -> region.getOwnedSections().forEach(sections::add));
        for (int i = 0; i < sections.size(); ++i) {
            final int chunkX = CoordinateUtils.getChunkX(sections.getLong(i)) << shift;
            final int chunkZ = CoordinateUtils.getChunkZ(sections.getLong(i)) << shift;
            final int size = 16 << shift;
            if (box == null || (box.maxX >= (chunkX << 4) && box.minX < (chunkX << 4) + size && box.maxZ >= (chunkZ << 4) && box.minZ < (chunkZ << 4) + size)) {
                borrow(world, chunkX, chunkZ);
            }
        }
        setContext(current);
    }

    /** Runs the action once in each region of the world, if the current thread holds the gate. */
    public static void forEachRegion(final ServerLevel world, final Runnable action) {
        ownRegions(world, null);
        final ThreadedRegion<TickRegionData, TickRegionSectionData> current = TickRegionScheduler.getCurrentRegion();
        final List<ThreadedRegion<TickRegionData, TickRegionSectionData>> regions = new ArrayList<>();
        world.regioniser.computeForAllRegions(regions::add);
        for (final ThreadedRegion<TickRegionData, TickRegionSectionData> region : regions) {
            setContext(region);
            action.run();
        }
        setContext(current);
    }

    /** Keeps the whole server from ticking until the gate is released. */
    public static void stopServer(final net.minecraft.server.MinecraftServer server) {
        if (LOCK.isHeldByCurrentThread()) {
            claimGlobal();
            for (final ServerLevel world : server.getAllLevels()) {
                ownRegions(world, null);
            }
        }
    }

    /** Runs the action once in each region of the world, and keeps the regions from ticking ever again. */
    static void retire(final ServerLevel world, final Runnable action) {
        forEachRegion(world, action);
        final List<ThreadedRegion<TickRegionData, TickRegionSectionData>> regions = new ArrayList<>();
        world.regioniser.computeForAllRegions(regions::add);
        final ThreadedRegion<TickRegionData, TickRegionSectionData> current = TickRegionScheduler.getCurrentRegion();
        if (current != null && current.regioniser.world == world) {
            setContext(null);
        }
        synchronized (MONITOR) {
            for (final ThreadedRegion<TickRegionData, TickRegionSectionData> region : regions) {
                region.getData().getRegionSchedulingHandle().markNonSchedulable();
                BORROWED.remove(region);
                TRANSIENT.remove(region);
                CAPTURES.remove(region);
            }
            TICKETS.removeIf(ticket -> ticket.world == world);
            MONITOR.notifyAll();
        }
    }

    private static void addTicket(final ServerLevel world, final int chunkX, final int chunkZ) {
        final long chunk = CoordinateUtils.getChunkKey(chunkX, chunkZ);
        final Long id = TICKET_IDS.getAndIncrement();
        final ChunkHolderManager manager = world.moonrise$getChunkTaskScheduler().chunkHolderManager;
        manager.addTicketAtLevel(Tickets.GATE, chunk, ChunkHolderManager.MAX_TICKET_LEVEL, id);
        TICKETS.add(new GateTicket(world, chunk, id));
        manager.processTicketUpdates(chunkX, chunkZ);
    }

    private static @Nullable ThreadedRegion<TickRegionData, TickRegionSectionData> borrow(final ServerLevel world, final int chunkX, final int chunkZ) {
        final long start = System.nanoTime();
        boolean warned = false;
        try {
            for (;;) {
                // regions may merge while waiting
                final ThreadedRegion<TickRegionData, TickRegionSectionData> region = world.regioniser.getRegionAtSynchronised(chunkX, chunkZ);
                if (region == null || region == home) {
                    return region;
                }
                synchronized (MONITOR) {
                    if (BORROWED.contains(region)) {
                        return region;
                    }
                    ThreadedRegion<TickRegionData, TickRegionSectionData> missing = null;
                    if (!tryBorrow(region)) {
                        missing = region;
                        final var targets = world.regioniser.getMergeTargets(region);
                        if (!targets.isEmpty()) {
                            missing = null;
                            for (final var target : targets) {
                                if (target != home && !BORROWED.contains(target) && !tryBorrow(target)) {
                                    missing = target;
                                }
                            }
                            if (missing == null) {
                                if (!world.regioniser.tryMarkTransientTicking(region, targets)) {
                                    continue;
                                }
                                BORROWED.add(region);
                                TRANSIENT.add(region);
                            }
                        }
                    }
                    if (missing == null) {
                        FRAMES.peek().owner.borrowed(System.nanoTime() - start);
                        return region;
                    }
                    wanted = missing;
                    warned = checkWait(start, warned, null, missing);
                    waitForChange(5L);
                }
            }
        } finally {
            if (wanted != null) {
                synchronized (MONITOR) {
                    wanted = null;
                    MONITOR.notifyAll();
                }
            }
        }
    }

    // must hold MONITOR
    private static boolean tryBorrow(final ThreadedRegion<TickRegionData, TickRegionSectionData> region) {
        if (PARKED.containsKey(region)) {
            final RegionizedWorldData data = region.getData().getWorldData();
            CAPTURES.put(region, data.suspendCaptures());
        } else if (!region.tryMarkTicking(() -> false)) {
            return false;
        }
        BORROWED.add(region);
        return true;
    }

    private static boolean checkWait(final long start, final boolean warned, @Nullable String what, final @Nullable ThreadedRegion<TickRegionData, TickRegionSectionData> region) {
        final long waited = System.nanoTime() - start;
        if (what == null && region != null && waited > WARN_AFTER) {
            what = "the region around " + region.getCenterChunk() + " in " + region.regioniser.world.getWorld().getName();
        }
        if (waited > FAIL_AFTER) {
            throw new IllegalStateException("Gave up waiting for " + what + " after 30 seconds (" + FRAMES.peek().owner + ")");
        }
        if (waited > WARN_AFTER && !warned) {
            LOGGER.warn("{} has been waiting for {} for 5 seconds", FRAMES.peek().owner, what);
            final Thread thread = region == null ? null : region.getData().getRegionSchedulingHandle().getTickingThread();
            if (thread != null) {
                final StringBuilder trace = new StringBuilder("It is ticked by ").append(thread.getName());
                for (final StackTraceElement element : thread.getStackTrace()) {
                    trace.append("\n\tat ").append(element);
                }
                LOGGER.warn(trace);
            }
        }
        return waited > WARN_AFTER;
    }

    private static void waitForChange(final long millis) {
        boolean interrupted = false;
        try {
            MONITOR.wait(millis);
        } catch (final InterruptedException ex) {
            interrupted = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
            Thread.onSpinWait();
        }
    }

    // ------------------------------------------------------------------ scheduler hooks

    /** Starts a tick of the region unless it was cancelled, waiting while the holder of the gate uses it. */
    public static boolean tryStartTick(final ThreadedRegion<TickRegionData, TickRegionSectionData> region, final BooleanSupplier cancelled) {
        if (wanted != region && region.tryMarkTicking(cancelled)) {
            return true;
        }
        synchronized (MONITOR) {
            while (!cancelled.getAsBoolean()) {
                if (wanted != region && !BORROWED.contains(region)) {
                    return region.tryMarkTicking(cancelled);
                }
                waitForChange(10L);
            }
        }
        return false;
    }

    public static void onTickEnd() {
        if (wanted != null) {
            synchronized (MONITOR) {
                MONITOR.notifyAll();
            }
        }
    }

    public static void startGlobalTick() {
        synchronized (MONITOR) {
            while (globalBorrowed || globalWanted) {
                waitForChange(10L);
            }
            globalTicking = true;
        }
    }

    public static void endGlobalTick() {
        synchronized (MONITOR) {
            globalTicking = false;
            MONITOR.notifyAll();
        }
    }

    // ------------------------------------------------------------------ context

    private static void setContext(final @Nullable ThreadedRegion<TickRegionData, TickRegionSectionData> region) {
        if (region == TickRegionScheduler.getCurrentRegion()) {
            return;
        }
        if (!TickRegionScheduler.switchRegion(region)) {
            foreignRegion = region;
            foreignData = region == null ? null : region.regioniser.world.worldRegionData.get();
        }
    }

    public static @Nullable ThreadedRegion<TickRegionData, TickRegionSectionData> foreignRegion() {
        return foreignRegion != null && LOCK.isHeldByCurrentThread() ? foreignRegion : null;
    }

    public static @Nullable RegionizedWorldData foreignData() {
        return foreignData != null && LOCK.isHeldByCurrentThread() ? foreignData : null;
    }
}
