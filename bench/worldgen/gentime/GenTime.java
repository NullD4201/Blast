package gentime;

import java.lang.management.ManagementFactory;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * -Dgentime.run=<반지름> 이면 서버가 시작된 뒤 청크를 직접 요청해 속도를 재고 서버를 종료한다. 콘솔 명령어를 쓰지 않으므로 명령어 처리 시간이 섞이지 않는다.
 * 첫 줄은 JIT 컴파일이 끝나지 않은 상태(1,024청크), 둘째 줄은 그 뒤의 속도다.
 *
 * <p>-Dgentime.order=<반지름> 이면 차원마다 청크를 하나씩 차례로 생성하고 서버를 종료한다. 장식까지 비교할 때 쓴다.
 *
 * <p>둘 다 지정하지 않으면 첫 forceload 명령어부터 오버월드의 요청한 청크가 모두 생성될 때까지의 시간을 출력한다. 반지름은 -Dgentime.radius 로 받는다.
 */
public final class GenTime extends JavaPlugin implements Listener {
    private final int radius = Integer.getInteger("gentime.radius", 32);
    private final AtomicInteger count = new AtomicInteger();
    private volatile long start;
    private volatile Map<String, Long> startCpu = Map.of();

    @Override
    public void onEnable() {
        this.getServer().getPluginManager().registerEvents(this, this);
        // 멈추지 않으면 생성한 뒤에 흐른 물이 지형 비교에 섞인다
        if (Boolean.getBoolean("gentime.freeze")) {
            this.getServer().getServerTickManager().setFrozen(true);
            System.out.println("GENTIME frozen");
        }
        final Integer run = Integer.getInteger("gentime.run");
        if (run != null) {
            this.getServer().getScheduler().runTaskLater(this, () -> this.measure("cold", 1000, 16, () -> this.measure("warm", 0, run, () -> {
                System.out.println("GENRUN done");
                this.getServer().getScheduler().runTask(this, () -> this.getServer().shutdown());
            })), 60);
        }
        final Integer order = Integer.getInteger("gentime.order");
        if (order != null) {
            this.getServer().getScheduler().runTaskLater(this, () -> this.generateInOrder(0, 0, order), 60);
        }
    }

    /** 앞 청크가 완성된 뒤에 다음 청크를 요청한다. 장식은 생성 순서에 따라 달라지므로 두 빌드를 비교하려면 순서가 같아야 한다. */
    private void generateInOrder(final int worldIndex, final int index, final int size) {
        if (worldIndex == this.getServer().getWorlds().size()) {
            System.out.println("GENORDER done");
            this.getServer().getScheduler().runTask(this, () -> this.getServer().shutdown());
            return;
        }
        if (index == 4 * size * size) {
            this.generateInOrder(worldIndex + 1, 0, size);
            return;
        }
        // 시작할 때 생성되는 스폰 주변과 떨어진 곳
        this.getServer().getWorlds().get(worldIndex).getChunkAtAsync(200 + index % (2 * size), 200 + index / (2 * size), true)
            .thenAccept(chunk -> this.generateInOrder(worldIndex, index + 1, size));
    }

    private void measure(final String name, final int center, final int size, final Runnable next) {
        final World world = this.getServer().getWorlds().getFirst();
        final AtomicInteger left = new AtomicInteger(4 * size * size);
        final Map<String, Long> before = cpuMillis();
        final long begin = System.nanoTime();
        for (int x = -size; x < size; x++) {
            for (int z = -size; z < size; z++) {
                world.getChunkAtAsync(center + x, center + z, true).thenAccept(chunk -> {
                    if (left.decrementAndGet() != 0) return;
                    final double seconds = (System.nanoTime() - begin) / 1e9;
                    final Map<String, Long> cpu = cpuMillis();
                    final StringBuilder line = new StringBuilder("GENRUN " + name + " " + 4 * size * size + " chunks " + Math.round(4 * size * size / seconds) + "/s");
                    before.forEach((kind, millis) -> line.append(String.format(java.util.Locale.ROOT, ", %s %.2f ms/chunk (%.1f cores)", kind,
                        (cpu.getOrDefault(kind, millis) - millis) / (4.0 * size * size), (cpu.getOrDefault(kind, millis) - millis) / 1e3 / seconds)));
                    System.out.println(line);
                    next.run();
                });
            }
        }
    }

    @EventHandler
    public void onCommand(final ServerCommandEvent event) {
        if (this.start == 0 && event.getCommand().contains("forceload add")) {
            this.startCpu = cpuMillis();
            this.start = System.nanoTime();
        }
    }

    @EventHandler
    public void onLoad(final ChunkLoadEvent event) {
        final int x = event.getChunk().getX(), z = event.getChunk().getZ();
        if (this.start == 0 || !event.isNewChunk() || event.getWorld().getEnvironment() != World.Environment.NORMAL
            || x < -this.radius || x >= this.radius || z < -this.radius || z >= this.radius) return;
        final int loaded = this.count.incrementAndGet();
        // 스폰 주변은 시작할 때 이미 생성될 수 있으므로, 새로 생성된 수와 마지막 시각을 계속 기록한다
        if (loaded % 256 == 0 || loaded >= 4 * this.radius * this.radius - 64) {
            final long millis = (System.nanoTime() - this.start) / 1_000_000;
            final Map<String, Long> cpu = cpuMillis();
            this.startCpu.forEach((name, before) -> cpu.computeIfPresent(name, (key, now) -> now - before));
            System.out.println("GENTIME " + loaded + " " + millis + " " + cpu);
        }
    }

    /** 스레드 종류별로 사용한 CPU 시간. 다른 프로그램이 CPU 를 함께 쓰더라도 경과 시간보다 덜 흔들린다. */
    private static Map<String, Long> cpuMillis() {
        final var threads = ManagementFactory.getThreadMXBean();
        final Map<String, Long> result = new TreeMap<>();
        for (final var info : threads.getThreadInfo(threads.getAllThreadIds())) {
            if (info == null) continue;
            final String name = info.getThreadName();
            final String kind = name.contains("Common Worker") ? "worker" : name.contains("Region Scheduler") || name.equals("Server thread") ? "tick" : "other";
            result.merge(kind, Math.max(0L, threads.getThreadCpuTime(info.getThreadId())) / 1_000_000, Long::sum);
        }
        return result;
    }
}
