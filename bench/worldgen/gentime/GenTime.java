package gentime;

import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** 첫 forceload 명령어부터 오버월드의 요청한 청크가 모두 생성될 때까지의 시간을 출력한다. 반지름은 -Dgentime.radius 로 받는다. */
public final class GenTime extends JavaPlugin implements Listener {
    private final int radius = Integer.getInteger("gentime.radius", 32);
    private final AtomicInteger count = new AtomicInteger();
    private volatile long start;

    @Override
    public void onEnable() {
        this.getServer().getPluginManager().registerEvents(this, this);
        // Blast 에서는 tick freeze 와 setFrozen 이 동작하지 않으므로 상태를 직접 바꾼다. 멈추지 않으면 생성한 뒤에 흐른 물이 지형 비교에 섞인다
        if (Boolean.getBoolean("gentime.freeze")) {
            try {
                final Object server = Class.forName("net.minecraft.server.MinecraftServer").getMethod("getServer").invoke(null);
                final Object manager = server.getClass().getMethod("tickRateManager").invoke(server);
                final var field = Class.forName("net.minecraft.world.TickRateManager").getDeclaredField("runGameElements");
                field.setAccessible(true);
                field.setBoolean(manager, false);
                System.out.println("GENTIME frozen");
            } catch (final ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    @EventHandler
    public void onCommand(final ServerCommandEvent event) {
        if (this.start == 0 && event.getCommand().contains("forceload add")) this.start = System.nanoTime();
    }

    @EventHandler
    public void onLoad(final ChunkLoadEvent event) {
        final int x = event.getChunk().getX(), z = event.getChunk().getZ();
        if (this.start == 0 || !event.isNewChunk() || event.getWorld().getEnvironment() != World.Environment.NORMAL
            || x < -this.radius || x >= this.radius || z < -this.radius || z >= this.radius) return;
        final int loaded = this.count.incrementAndGet();
        // 스폰 주변은 시작할 때 이미 생성될 수 있으므로, 새로 생성된 수와 마지막 시각을 계속 기록한다
        if (loaded % 256 == 0 || loaded >= 4 * this.radius * this.radius - 64) {
            System.out.println("GENTIME " + loaded + " " + (System.nanoTime() - this.start) / 1_000_000);
        }
    }
}
