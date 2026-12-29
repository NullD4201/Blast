import blast.BlastConfig;
import ca.spottedleaf.moonrise.common.util.CoordinateUtils;
import io.papermc.paper.threadedregions.ThreadedRegionizer;
import io.papermc.paper.threadedregions.ThreadedRegionizer.ThreadedRegion;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;

/**
 * region 을 틱하는 도중에 청크를 추가하고 제거하면서 분할과 병합의 불변 조건을 검사한다.
 *
 * <ul>
 *   <li>한 region 을 두 스레드가 동시에 틱하지 않는다.</li>
 *   <li>틱하는 동안 region 이 소유한 구역은 바뀌지 않는다.</li>
 *   <li>분할과 병합을 거쳐도 region 데이터가 없어지거나 중복되지 않는다.</li>
 *   <li>호환 게이트처럼 병합을 기다리는 region 까지 함께 점유했다가 놓아도 위 조건이 유지된다.</li>
 *   <li>작업이 끝나면 가까운 구역은 같은 region 에, 떨어진 무리는 다른 region 에 속한다.</li>
 * </ul>
 *
 * 사용법: {@code java -cp <서버 클래스 경로> bench/RegionTest.java [초] [안전 모드 여부]}
 */
public final class RegionTest {
    static final int SHIFT = Integer.getInteger("blast.bench.grid", 4);
    static final int CREATE_RADIUS = Math.max(1, 8 >> SHIFT);
    static final int MERGE_RADIUS = 1;
    static final int MOVERS = 4;
    static final int TICKERS = 6;

    static final Set<Data> LIVE = ConcurrentHashMap.newKeySet();
    static final Set<Data> UNCLAIMED = ConcurrentHashMap.newKeySet();
    static final AtomicLong RETIRED = new AtomicLong();
    static final AtomicLong TICKED = new AtomicLong();
    static final AtomicInteger MERGES = new AtomicInteger();
    static final AtomicInteger SPLITS = new AtomicInteger();
    static final AtomicInteger MAX_REGIONS = new AtomicInteger();
    static final AtomicLong BORROWED = new AtomicLong();
    static final AtomicLong BORROWED_TRANSIENT = new AtomicLong();
    static volatile Throwable failure;

    static final class Section implements ThreadedRegionizer.ThreadedRegionSectionData {}

    static final class Data implements ThreadedRegionizer.ThreadedRegionData<Data, Section> {
        final ThreadedRegion<Data, Section> region;
        final Long2LongOpenHashMap counters = new Long2LongOpenHashMap();
        final AtomicBoolean busy = new AtomicBoolean();
        volatile boolean active;

        Data(final ThreadedRegion<Data, Section> region) {
            this.region = region;
        }

        long sum() {
            return this.counters.values().longStream().sum();
        }

        @Override
        public void split(final ThreadedRegionizer<Data, Section> regioniser, final Long2ReferenceOpenHashMap<ThreadedRegion<Data, Section>> into,
                          final ReferenceOpenHashSet<ThreadedRegion<Data, Section>> regions) {
            SPLITS.incrementAndGet();
            this.claim();
            this.counters.long2LongEntrySet().fastForEach(entry -> {
                final ThreadedRegion<Data, Section> target = into.get(entry.getLongKey());
                if (target == null) {
                    RETIRED.addAndGet(entry.getLongValue());
                } else {
                    target.getData().counters.addTo(entry.getLongKey(), entry.getLongValue());
                }
            });
        }

        @Override
        public void mergeInto(final ThreadedRegion<Data, Section> into) {
            MERGES.incrementAndGet();
            this.claim();
            this.counters.long2LongEntrySet().fastForEach(entry -> into.getData().counters.addTo(entry.getLongKey(), entry.getLongValue()));
        }

        private void claim() {
            check(!this.busy.get(), "틱하는 region 을 분할하거나 병합함");
            check(UNCLAIMED.remove(this), "region 데이터를 두 번 옮김");
        }
    }

    static final class Callbacks implements ThreadedRegionizer.RegionCallbacks<Data, Section> {
        @Override public Section createNewSectionData(final int x, final int z, final int shift) { return new Section(); }
        @Override public Data createNewData(final ThreadedRegion<Data, Section> region) { return new Data(region); }
        @Override public void onRegionCreate(final ThreadedRegion<Data, Section> region) {
            LIVE.add(region.getData());
            MAX_REGIONS.accumulateAndGet(LIVE.size(), Math::max);
        }
        @Override public void onRegionDestroy(final ThreadedRegion<Data, Section> region) {
            check(LIVE.remove(region.getData()), "없는 region 을 제거함");
            UNCLAIMED.add(region.getData());
        }
        @Override public void onRegionActive(final ThreadedRegion<Data, Section> region) { region.getData().active = true; }
        @Override public void onRegionInactive(final ThreadedRegion<Data, Section> region) { region.getData().active = false; }
        @Override public void preMerge(final ThreadedRegion<Data, Section> from, final ThreadedRegion<Data, Section> into) {}
        @Override public void preSplit(final ThreadedRegion<Data, Section> from, final List<ThreadedRegion<Data, Section>> into) {}
    }

    static void check(final boolean condition, final String message) {
        if (!condition) {
            final IllegalStateException error = new IllegalStateException(message);
            failure = error;
            throw error;
        }
    }

    static boolean tick(final Data data) {
        if (!data.active || !data.region.tryMarkTicking(() -> false)) {
            return false;
        }
        check(data.busy.compareAndSet(false, true), "두 스레드가 같은 region 을 틱함");
        final Set<Long> before = new HashSet<>();
        for (final LongIterator it = data.region.getOwnedSectionsUnsynchronised(); it.hasNext();) {
            final long key = it.nextLong();
            before.add(key);
            data.counters.addTo(key, 1L);
            TICKED.incrementAndGet();
        }
        LockSupport.parkNanos(ThreadLocalRandom.current().nextInt(200_000));
        final Set<Long> after = new HashSet<>();
        // 틱하는 동안 새 구역은 region 에 추가되지 않고, 병합을 기다리는 region 에 들어가야 한다.
        for (final LongIterator it = data.region.getOwnedSectionsUnsynchronised(); it.hasNext();) {
            after.add(it.nextLong());
        }
        check(before.equals(after), "틱하는 동안 region 의 구역이 바뀜");
        check(data.busy.compareAndSet(true, false), "틱이 끝나기 전에 상태가 바뀜");
        data.region.markNotTicking();
        return true;
    }

    /** 호환 게이트처럼 여러 region 을 점유한다. 병합을 기다리는 region 은 병합 대상을 모두 점유해야 점유할 수 있다. */
    static void borrow(final ThreadedRegionizer<Data, Section> regions) {
        final List<ThreadedRegion<Data, Section>> held = new ArrayList<>();
        final List<ThreadedRegion<Data, Section>> waiting = new ArrayList<>();
        for (int round = 0; round < 3; ++round) {
            for (final Data data : LIVE) {
                final ThreadedRegion<Data, Section> region = data.region;
                if (held.contains(region) || waiting.contains(region)) {
                    continue;
                }
                if (region.tryMarkTicking(() -> false)) {
                    hold(region, held);
                    continue;
                }
                final List<ThreadedRegion<Data, Section>> targets = regions.getMergeTargets(region);
                boolean all = !targets.isEmpty();
                for (final ThreadedRegion<Data, Section> target : targets) {
                    if (!held.contains(target) && !waiting.contains(target)) {
                        if (target.tryMarkTicking(() -> false)) {
                            hold(target, held);
                        } else {
                            all = false;
                        }
                    }
                }
                if (all && regions.tryMarkTransientTicking(region, targets)) {
                    hold(region, waiting);
                }
            }
            LockSupport.parkNanos(ThreadLocalRandom.current().nextInt(100_000));
        }
        BORROWED.addAndGet(held.size());
        BORROWED_TRANSIENT.addAndGet(waiting.size());
        held.forEach(region -> check(region.getData().busy.compareAndSet(true, false), "놓기 전에 상태가 바뀜"));
        waiting.forEach(region -> check(region.getData().busy.compareAndSet(true, false), "놓기 전에 상태가 바뀜"));
        if (!waiting.isEmpty()) {
            regions.releaseTransient(waiting);
        }
        held.forEach(ThreadedRegion::markNotTicking);
    }

    static void hold(final ThreadedRegion<Data, Section> region, final List<ThreadedRegion<Data, Section>> list) {
        final Data data = region.getData();
        check(data.busy.compareAndSet(false, true), "틱하는 region 을 점유함");
        list.add(region);
        for (final LongIterator it = region.getOwnedSectionsUnsynchronised(); it.hasNext();) {
            data.counters.addTo(it.nextLong(), 1L);
            TICKED.incrementAndGet();
        }
    }

    /** 플레이어처럼 이동하며 주변 청크를 추가하고 제거한다. 같은 구역의 변경은 구역 잠금으로 직렬화한다. */
    static void move(final ThreadedRegionizer<Data, Section> regions, final ConcurrentHashMap<Long, AtomicInteger> refs, final Object[] locks,
                     final long seed, final long end) {
        final SplittableRandom random = new SplittableRandom(seed);
        final int[][] at = new int[5][2];
        final int[][] velocity = new int[5][2];
        for (int i = 0; i < at.length; ++i) {
            at[i][0] = random.nextInt(-160, 160);
            at[i][1] = random.nextInt(-160, 160);
            around(regions, refs, locks, at[i][0], at[i][1], 1);
        }
        while (System.nanoTime() < end && failure == null) {
            final int i = random.nextInt(at.length);
            if (random.nextInt(20) == 0) {
                velocity[i][0] = random.nextInt(-3, 4);
                velocity[i][1] = random.nextInt(-3, 4);
            }
            final int x = Math.clamp(at[i][0] + velocity[i][0], -160, 160);
            final int z = Math.clamp(at[i][1] + velocity[i][1], -160, 160);
            around(regions, refs, locks, x, z, 1);
            around(regions, refs, locks, at[i][0], at[i][1], -1);
            at[i][0] = x;
            at[i][1] = z;
        }
        for (final int[] pos : at) {
            around(regions, refs, locks, pos[0], pos[1], -1);
        }
    }

    static void around(final ThreadedRegionizer<Data, Section> regions, final ConcurrentHashMap<Long, AtomicInteger> refs, final Object[] locks,
                       final int centerX, final int centerZ, final int change) {
        for (int x = centerX - 4; x <= centerX + 4; ++x) {
            for (int z = centerZ - 4; z <= centerZ + 4; ++z) {
                synchronized (locks[((x >> SHIFT) * 31 + (z >> SHIFT)) & (locks.length - 1)]) {
                    final AtomicInteger count = refs.computeIfAbsent(CoordinateUtils.getChunkKey(x, z), key -> new AtomicInteger());
                    final int now = count.addAndGet(change);
                    if (change > 0 && now == 1) {
                        regions.addChunk(x, z);
                    } else if (change < 0 && now == 0) {
                        regions.removeChunk(x, z);
                    }
                }
            }
        }
    }

    static void settle() {
        for (int i = 0; i < 50; ++i) {
            for (final Data data : LIVE) {
                tick(data);
            }
        }
    }

    public static void main(final String[] args) throws Exception {
        final int seconds = args.length > 0 ? Integer.parseInt(args[0]) : 20;
        final boolean safeMode = args.length > 1 && Boolean.parseBoolean(args[1]);
        BlastConfig.regionThreading = !safeMode;
        final ThreadedRegionizer<Data, Section> regions = new ThreadedRegionizer<>(8, 1.0 / 6.0, CREATE_RADIUS, MERGE_RADIUS, SHIFT, null, new Callbacks());

        // 고정된 두 무리: 처음에는 떨어져 있다가 다리로 이어지고, 다리가 없어지면 다시 나뉜다.
        regions.addChunk(0, 0);
        regions.addChunk(1600, 0);
        settle();
        check(LIVE.size() == (safeMode ? 1 : 2), "떨어진 청크의 region 수: " + LIVE.size());
        for (int x = 1 << SHIFT; x < 1600; x += 1 << SHIFT) regions.addChunk(x, 0);
        settle();
        check(LIVE.size() == 1, "이어진 청크의 region 수: " + LIVE.size());
        for (int x = 1 << SHIFT; x < 1600; x += 1 << SHIFT) regions.removeChunk(x, 0);
        settle();
        check(LIVE.size() == (safeMode ? 1 : 2), "다시 떨어진 청크의 region 수: " + LIVE.size());
        regions.removeChunk(0, 0);
        regions.removeChunk(1600, 0);
        settle();
        check(LIVE.isEmpty(), "청크가 없는데 남은 region 수: " + LIVE.size());
        System.out.println("고정 시험 통과");

        final long end = System.nanoTime() + seconds * 1_000_000_000L;
        final ConcurrentHashMap<Long, AtomicInteger> refs = new ConcurrentHashMap<>();
        final Object[] locks = new Object[1024];
        for (int i = 0; i < locks.length; ++i) locks[i] = new Object();
        final AtomicBoolean moving = new AtomicBoolean(true);
        final List<Thread> movers = new ArrayList<>();
        final List<Thread> tickers = new ArrayList<>();
        for (int i = 0; i < MOVERS; ++i) {
            final long seed = 42L + i;
            movers.add(start(() -> move(regions, refs, locks, seed, end)));
        }
        for (int i = 0; i < TICKERS; ++i) {
            tickers.add(start(() -> {
                while (moving.get() && failure == null) {
                    for (final Data data : LIVE) tick(data);
                }
            }));
        }
        tickers.add(start(() -> {
            while (moving.get() && failure == null) {
                borrow(regions);
                LockSupport.parkNanos(200_000);
            }
        }));
        // 움직이는 동안의 최종 배치도 검사할 수 있도록 고정 청크를 따로 둔다.
        for (int i = 0; i < 6; ++i) regions.addChunk(2000 + i * 200, 2000);
        for (final Thread mover : movers) mover.join();
        moving.set(false);
        for (final Thread ticker : tickers) ticker.join();
        if (failure == null) {
            settle();
            check(LIVE.size() == (safeMode ? 1 : 6), "마지막 region 수: " + LIVE.size());
            final long live = LIVE.stream().mapToLong(Data::sum).sum();
            final long gone = UNCLAIMED.stream().mapToLong(Data::sum).sum();
            check(live + gone + RETIRED.get() == TICKED.get(), "region 데이터 합계가 다름: " + (live + gone + RETIRED.get()) + " / " + TICKED.get());
        }
        System.out.printf("구역 틱 %,d회, 병합 %,d회, 분할 %,d회, 동시에 존재한 region 최대 %d개%n", TICKED.get(), MERGES.get(), SPLITS.get(), MAX_REGIONS.get());
        System.out.printf("점유한 region %,d개, 병합을 기다리는 도중에 점유한 region %,d개%n", BORROWED.get(), BORROWED_TRANSIENT.get());
        if (failure != null) {
            failure.printStackTrace();
            System.exit(1);
        }
        System.out.println("통과");
        System.exit(0);
    }

    static Thread start(final Runnable run) {
        final Thread thread = new Thread(() -> {
            try {
                run.run();
            } catch (final Throwable ex) {
                failure = ex;
            }
        });
        thread.start();
        return thread;
    }
}
