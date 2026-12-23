package gatemod;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/** region 을 모르는 모드. 이벤트 리스너와 Mixin 에서 다른 region 의 블록을 바로 사용한다. */
@Mod("gatemod")
public final class GateMod {

    private static final class Probe {
        final AtomicLong calls = new AtomicLong();
        final AtomicInteger running = new AtomicInteger();
        final AtomicInteger most = new AtomicInteger();

        void run(final Runnable action) {
            this.calls.incrementAndGet();
            this.most.accumulateAndGet(this.running.incrementAndGet(), Math::max);
            try {
                for (int i = 0; i < 500; ++i) {
                    Thread.onSpinWait();
                }
                action.run();
            } finally {
                this.running.decrementAndGet();
            }
        }

        @Override
        public String toString() {
            return this.calls + "(max " + this.most + ")";
        }
    }

    private static final Map<String, Probe> PROBES = new ConcurrentHashMap<>();
    private static final Map<Integer, Integer> PLAIN = new HashMap<>(); // 동시에 접근하면 깨지는 맵
    private static long plainTotal;
    private static final AtomicLong FAILURES = new AtomicLong();
    private static final AtomicLong ACCESSES = new AtomicLong();

    public GateMod() {
        NeoForge.EVENT_BUS.addListener(PlayerTickEvent.Post.class, event -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                probe("listener", () -> {
                    count(player.getId());
                    ACCESSES.addAndGet(((PlayerAccess)player).gatemod$marker());
                    if (player.tickCount % 40 == 0) {
                        touch(player);
                    }
                    if (player.tickCount % 5 == 0) {
                        roam(player);
                    }
                });
            }
        });
        NeoForge.EVENT_BUS.addListener(RegisterCommandsEvent.class, event -> event.getDispatcher().register(Commands.literal("gatemod").executes(context -> {
            final String report = report();
            context.getSource().sendSuccess(() -> Component.literal(report), false);
            return 1;
        })));
    }

    public static void probe(final String name, final Runnable action) {
        PROBES.computeIfAbsent(name, key -> new Probe()).run(() -> {
            try {
                action.run();
            } catch (final Throwable thr) {
                if (FAILURES.incrementAndGet() <= 20L) {
                    System.err.println("GATETEST failure in mod " + name);
                    thr.printStackTrace();
                }
            }
        });
    }

    /** 직렬로 실행되는 코드에서만 호출한다. */
    public static void count(final int key) {
        PLAIN.merge(key, 1, Integer::sum);
        ++plainTotal;
    }

    public static void touch(final ServerPlayer player) {
        final ServerLevel level = player.level();
        final BlockPos pos = new BlockPos(6000 * (player.getId() % 2 == 0 ? 1 : -1), 210, 3);
        final var block = player.tickCount % 80 == 0 ? Blocks.STONE : Blocks.GLASS;
        level.setBlock(pos, block.defaultBlockState(), 3);
        if (!level.getBlockState(pos).is(block)) {
            throw new IllegalStateException("block change was lost");
        }
    }

    /** 게이트를 놓으면 언로드되는 청크를 여러 플레이어가 번갈아 사용한다. 기다리는 동안 region 이 사라질 수 있다. */
    private static void roam(final ServerPlayer player) {
        final ServerLevel level = player.level();
        final BlockPos pos = new BlockPos(9000 + 1024 * java.util.concurrent.ThreadLocalRandom.current().nextInt(3), 210, 9000);
        final var block = player.getRandom().nextBoolean() ? Blocks.STONE : Blocks.GLASS;
        level.setBlock(pos, block.defaultBlockState(), 3);
        if (!level.getBlockState(pos).is(block)) {
            throw new IllegalStateException("block change was lost");
        }
    }

    private static int most(final String name) {
        final Probe probe = PROBES.get(name);
        return probe == null ? 0 : probe.most.get();
    }

    private static String report() {
        final long sum = PLAIN.values().stream().mapToLong(Integer::longValue).sum();
        final boolean ok = sum == plainTotal && FAILURES.get() == 0L && ACCESSES.get() > 0L && most("listener") == 1 && most("automatic") == 1
            && most("serialized") == 1 && most("parallel") > 1 == blast.BlastConfig.regionThreading && most("version") == 1 && most("moved constructor") == 1 && most("moved tick") == 1 && most("disabled") == 0 && most("disabled class") == 0;
        return "GATETEST mod " + (ok ? "OK" : "FAILED") + " calls=" + sum + "/" + plainTotal + " failures=" + FAILURES + " " + PROBES;
    }
}
