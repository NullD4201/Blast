package apitest;

import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** 시험은 서버와 별개인 스레드에서 차례로 실행하고, 월드를 사용하는 부분만 담당 region 에서 실행한다. */
abstract class Checks {

    interface Body {
        void run() throws Exception;
    }

    static final Map<Integer, CompletableFuture<String>> QUESTIONS = new ConcurrentHashMap<>();
    static final AtomicInteger IDS = new AtomicInteger();
    static int passed, failed;
    static String mode = "";

    final JavaPlugin plugin;

    Checks(final JavaPlugin plugin) {
        this.plugin = plugin;
    }

    abstract void run() throws Exception;

    void test(final String name, final Body body) {
        final long start = System.nanoTime();
        try {
            body.run();
            passed++;
            this.plugin.getLogger().info("APITEST ok   " + name + " (" + (System.nanoTime() - start) / 1_000_000 + "ms)");
        } catch (final Throwable thr) {
            failed++;
            final Throwable cause = thr instanceof final java.util.concurrent.ExecutionException ex ? ex.getCause() : thr;
            this.plugin.getLogger().warning("APITEST FAIL " + name + ": " + cause);
            cause.printStackTrace();
        }
    }

    static void check(final boolean condition, final Object message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    static void same(final Object expected, final Object actual) {
        check(java.util.Objects.equals(expected, actual), "expected " + expected + " but was " + actual);
    }

    static void near(final double expected, final double actual) {
        check(Math.abs(expected - actual) < 0.01, "expected " + expected + " but was " + actual);
    }

    static Player bot(final int index) {
        return Bukkit.getPlayerExact("Bot0" + index);
    }

    /** 접속한 봇이 실제로 받은 것을 묻는다. */
    String ask(final int bot, final String question) throws Exception {
        final int id = IDS.incrementAndGet();
        final CompletableFuture<String> answer = new CompletableFuture<>();
        QUESTIONS.put(id, answer);
        this.plugin.getLogger().info("APIASK " + id + " " + bot + " " + question);
        return answer.get(10, TimeUnit.SECONDS);
    }

    void sees(final int bot, final String question, final String expected) throws Exception {
        this.until(expected, () -> this.ask(bot, question));
    }

    void reconnect(final int index) throws Exception {
        final Player before = bot(index);
        same("ok", this.ask(index, "disconnect"));
        this.until("true", () -> this.ask(index, "drained"));
        this.untilTrue(() -> bot(index) == null);
        same("ok", this.ask(index, "connect"));
        this.until("true", () -> this.ask(index, "ready"));
        this.untilTrue(() -> bot(index) != null && bot(index) != before && bot(index).isConnected());
    }

    /** 잠시 뒤에도 바뀌지 않아야 하는 값을 확인한다. */
    void keepsSeeing(final int bot, final String question, final String expected) throws Exception {
        this.sees(bot, question, expected);
        Thread.sleep(400);
        same(expected, this.ask(bot, question));
    }

    void until(final Object expected, final Callable<?> actual) throws Exception {
        final long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        Object last;
        do {
            last = actual.call();
            if (java.util.Objects.equals(expected, last)) {
                return;
            }
            Thread.sleep(50);
        } while (System.nanoTime() < end);
        same(expected, last);
    }

    void untilTrue(final Callable<Boolean> condition) throws Exception {
        this.until(true, condition);
    }

    <T> T at(final Location location, final Callable<T> code) throws Exception {
        final CompletableFuture<T> result = new CompletableFuture<>();
        Bukkit.getRegionScheduler().execute(this.plugin, location, () -> complete(result, code));
        return result.get(15, TimeUnit.SECONDS);
    }

    <T> T on(final Entity entity, final Callable<T> code) throws Exception {
        final CompletableFuture<T> result = new CompletableFuture<>();
        if (!entity.getScheduler().execute(this.plugin, () -> complete(result, code), () -> result.completeExceptionally(new IllegalStateException("retired")), 1L)) {
            throw new IllegalStateException("removed: " + entity.getType());
        }
        return result.get(15, TimeUnit.SECONDS);
    }

    private static <T> void complete(final CompletableFuture<T> result, final Callable<T> code) {
        try {
            result.complete(code.call());
        } catch (final Throwable thr) {
            result.completeExceptionally(thr);
        }
    }

    /** 게임 규칙을 바꾸기 전에 청크와 함께 생성된 몹을 없앤다. */
    static void removeMobs(final JavaPlugin plugin) throws Exception {
        final Location center = bot(0).getLocation();
        final CompletableFuture<Void> result = new CompletableFuture<>();
        Bukkit.getRegionScheduler().execute(plugin, center, () -> complete(result, () -> {
            center.getWorld().getNearbyLivingEntities(center, 64, entity -> !(entity instanceof Player)).forEach(Entity::remove);
            return null;
        }));
        result.get(15, TimeUnit.SECONDS);
    }

    /** 플러그인이 플레이어의 이동을 취소하는 동안 실행한다. */
    void withoutMovement(final int bot, final Body body) throws Exception {
        final AtomicInteger cancelled = new AtomicInteger();
        final org.bukkit.event.Listener listener = new org.bukkit.event.Listener() {
        };
        Bukkit.getPluginManager().registerEvent(org.bukkit.event.player.PlayerMoveEvent.class, listener, org.bukkit.event.EventPriority.NORMAL, (ignored, event) -> {
            if (event instanceof final org.bukkit.event.player.PlayerMoveEvent move && !(event instanceof org.bukkit.event.player.PlayerTeleportEvent)
                && move.getPlayer().equals(bot(bot))) {
                move.setCancelled(true);
                cancelled.incrementAndGet();
            }
        }, this.plugin);
        try {
            body.run();
            for (int i = 1; i <= 50 && cancelled.get() == 0; i++) { // 서버가 바쁘면 이동을 늦게 처리한다
                this.ask(bot, "look " + i * 7);
                Thread.sleep(100);
            }
        } finally {
            org.bukkit.event.HandlerList.unregisterAll(listener);
        }
        check(cancelled.get() > 0, "no movement was cancelled");
    }

    void teleport(final Entity entity, final Location location) throws Exception {
        check(entity.teleportAsync(location).get(15, TimeUnit.SECONDS), "teleport failed");
    }
}
