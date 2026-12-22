package apitest;

import blast.api.BlastApi;
import blast.api.RegionInfo;
import blast.threads.BlastThreads;
import blast.threads.RegionLocal;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.bukkit.Location;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.entity.ArmorStand;
import org.bukkit.plugin.java.JavaPlugin;

/** blast-mixin-api 중 모드가 실행 중에 사용하는 부분 */
final class ThreadChecks extends Checks {

    ThreadChecks(final JavaPlugin plugin) {
        super(plugin);
    }

    private static BlockPos pos(final Location at) {
        return new BlockPos(at.getBlockX(), at.getBlockY(), at.getBlockZ());
    }

    @Override
    void run() throws Exception {
        final BlastApi api = BlastApi.of(this.plugin);
        final Location home = bot(0).getLocation(), left = home.clone().add(20000, 0, 40000), right = left.clone().add(1600, 0, 0);
        final ServerLevel level = ((CraftWorld) home.getWorld()).getHandle();
        this.test("threads: position and entity", () -> {
            check(!BlastThreads.isOwned(level, pos(home)), "owned by another thread");
            final CompletableFuture<Boolean> owned = new CompletableFuture<>();
            BlastThreads.runAt(level, pos(left), () -> owned.complete(BlastThreads.isOwned(level, pos(left))));
            same(true, owned.get(10, TimeUnit.SECONDS));
            final ArmorStand stand = this.at(home, () -> home.getWorld().spawn(home, ArmorStand.class));
            final var handle = ((CraftEntity) stand).getHandleRaw();
            final CompletableFuture<Boolean> entity = new CompletableFuture<>();
            BlastThreads.runFor(handle, () -> entity.complete(BlastThreads.isOwned(handle)));
            same(true, entity.get(10, TimeUnit.SECONDS));
            this.on(stand, () -> {
                stand.remove();
                return null;
            });
            final AtomicInteger removed = new AtomicInteger();
            BlastThreads.runFor(handle, () -> removed.addAndGet(100), removed::incrementAndGet);
            this.until(1, removed::get);
        });
        this.test("threads: region local", () -> {
            final RegionLocal<Integer> value = RegionLocal.create(() -> 1, Integer::sum);
            try {
                value.get();
                check(false, "no exception");
            } catch (final IllegalStateException expected) {
                check(expected.getMessage().contains("runAt"), expected);
            }
            this.hold(left, true);
            this.hold(right, true);
            this.untilTrue(() -> this.at(left, () -> left.isChunkLoaded()) && this.at(right, () -> right.isChunkLoaded()));
            this.at(left, () -> {
                same(1, value.get());
                value.set(5);
                return null;
            });
            if (mode.equals("api-safe")) { // region 이 하나뿐이다
                same(5, this.at(right, value::get));
                this.hold(left, false);
                this.hold(right, false);
                return;
            }
            check(id(api, left) != id(api, right), "the regions are not separate");
            this.at(right, () -> {
                same(1, value.get());
                value.set(7);
                return null;
            });
            for (int x = 64; x < 1600; x += 64) {
                this.hold(left.clone().add(x, 0, 0), true);
            }
            this.untilTrue(() -> id(api, left) == id(api, right));
            same(12, this.at(left, value::get));
            for (int x = 64; x < 1600; x += 64) {
                this.hold(left.clone().add(x, 0, 0), false);
            }
            this.untilTrue(() -> id(api, left) != id(api, right));
            this.at(left, () -> {
                same(12, value.get());
                value.set(20);
                return null;
            });
            same(12, this.at(right, value::get));
            this.hold(left, false);
            this.hold(right, false);
        });
    }

    private static long id(final BlastApi api, final Location at) {
        return api.regions().at(at).map(RegionInfo.Region::id).orElseThrow();
    }

    private void hold(final Location at, final boolean hold) throws Exception {
        this.at(at, () -> hold ? at.getWorld().addPluginChunkTicket(at.getBlockX() >> 4, at.getBlockZ() >> 4, this.plugin)
            : at.getWorld().removePluginChunkTicket(at.getBlockX() >> 4, at.getBlockZ() >> 4, this.plugin));
    }
}
