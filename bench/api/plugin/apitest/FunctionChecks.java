package apitest;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.ArmorStand;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.Objective;

/** 데이터 팩의 minecraft:tick, minecraft:load 함수. 봇 근처와 멀리 떨어진 곳에 region 이 있을 때 확인한다. */
final class FunctionChecks extends Checks {

    private static final String NAME = "apitest"; // 데이터 팩, 점수판 목표, 엔티티 태그의 이름

    private final Path pack = Bukkit.getWorldContainer().toPath().resolve("world/datapacks/" + NAME);
    private int ticks; // 전역 스레드에서만 사용한다

    FunctionChecks(final JavaPlugin plugin) {
        super(plugin);
    }

    /** 같은 전역 틱에서 읽은 값 */
    private record Sample(int ticks, long time, int runs, int bot, int loads) {}

    private <T> T global(final Callable<T> code) throws Exception {
        final CompletableFuture<T> result = new CompletableFuture<>();
        Bukkit.getGlobalRegionScheduler().execute(this.plugin, () -> {
            try {
                result.complete(code.call());
            } catch (final Throwable thr) {
                result.completeExceptionally(thr);
            }
        });
        return result.get(30, TimeUnit.SECONDS);
    }

    private Sample sample() throws Exception {
        // 반복 작업보다 먼저 실행되는지에 따라 1 이 달라지지 않도록 다음 틱의 반복 작업에서 읽는다
        final CompletableFuture<Sample> result = new CompletableFuture<>();
        this.global(() -> this.next = result);
        return result.get(15, TimeUnit.SECONDS);
    }

    private CompletableFuture<Sample> next; // 전역 스레드에서만 사용한다

    private void tick() {
        this.ticks++;
        final CompletableFuture<Sample> result = this.next;
        if (result == null) {
            return;
        }
        this.next = null;
        try {
            final Objective objective = Bukkit.getScoreboardManager().getMainScoreboard().getObjective(NAME);
            // World#getGameTime 은 게이트 안에서 빌린 region 의 값이고, 그 region 이 틱하기 전에는 1틱 늦다
            final long time = ((org.bukkit.craftbukkit.CraftWorld) Bukkit.getWorlds().getFirst()).getHandle().serverLevelData.getGameTime();
            result.complete(objective == null ? new Sample(this.ticks, 0, 0, 0, 0) : new Sample(this.ticks, time,
                objective.getScore("runs").getScore(), objective.getScore(bot(0).getName()).getScore(), objective.getScore("loads").getScore()));
        } catch (final Throwable thr) {
            result.completeExceptionally(thr);
        }
    }

    private void reload() throws Exception {
        final CompletableFuture<Void> reloaded = new CompletableFuture<>();
        final Listener listener = new Listener() {
        };
        Bukkit.getPluginManager().registerEvent(io.papermc.paper.event.server.ServerResourcesReloadedEvent.class, listener, org.bukkit.event.EventPriority.NORMAL,
            (ignored, event) -> reloaded.complete(null), this.plugin);
        try {
            this.global(() -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "minecraft:reload"));
            reloaded.get(30, TimeUnit.SECONDS);
        } finally {
            HandlerList.unregisterAll(listener);
        }
    }

    private void write(final String file, final String... lines) throws Exception {
        final Path path = this.pack.resolve(file);
        Files.createDirectories(path.getParent());
        Files.writeString(path, String.join("\n", lines) + "\n");
    }

    private static String position(final Location at) {
        return at.getBlockX() + " " + at.getBlockY() + " " + at.getBlockZ();
    }

    private void frozen(final boolean frozen) throws Exception {
        this.global(() -> {
            Bukkit.getServerTickManager().setFrozen(frozen);
            return null;
        });
        Thread.sleep(300);
    }

    @Override
    void run() throws Exception {
        final Location home = bot(0).getLocation().add(0, 6, 8).toBlockLocation(), far = home.clone().add(24000, 0, 0);
        far.getWorld().getChunkAtAsync(far).get(15, TimeUnit.SECONDS);
        this.at(far, () -> far.getWorld().addPluginChunkTicket(far.getBlockX() >> 4, far.getBlockZ() >> 4, this.plugin));
        final List<Location> sites = List.of(home, far);
        final ArmorStand[] stands = new ArmorStand[2];
        for (int i = 0; i < stands.length; i++) {
            final Location site = sites.get(i);
            stands[i] = this.at(site, () -> site.getWorld().spawn(site.clone().add(2.5, 0, 0.5), ArmorStand.class, stand -> {
                stand.setGravity(false);
                stand.addScoreboardTag(NAME);
            }));
        }

        this.write("pack.mcmeta", "{\"pack\": {\"description\": \"Blast API test\", \"min_format\": 121, \"max_format\": 121}}");
        this.write("data/minecraft/tags/function/load.json", "{\"values\": [\"apitest:load\"]}");
        this.write("data/minecraft/tags/function/tick.json", "{\"values\": [\"apitest:tick\"]}");
        this.write("data/apitest/function/load.mcfunction",
            "scoreboard objectives add apitest dummy",
            "scoreboard players add loads apitest 1");
        this.write("data/apitest/function/tick.mcfunction",
            "scoreboard players add runs apitest 1",
            "execute as @a run scoreboard players add @s apitest 1",
            "setblock " + position(home) + " minecraft:gold_block",
            "setblock " + position(far) + " minecraft:gold_block",
            "execute as @e[tag=apitest] at @s run setblock ~ ~3 ~ minecraft:emerald_block");
        final var counter = Bukkit.getGlobalRegionScheduler().runAtFixedRate(this.plugin, task -> this.tick(), 1L, 1L);
        try {
            this.tests(sites, stands);
        } finally {
            this.frozen(false);
            try (var files = Files.walk(this.pack)) {
                for (final Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(file);
                }
            }
            this.reload();
            counter.cancel();
            this.global(() -> {
                final Objective objective = Bukkit.getScoreboardManager().getMainScoreboard().getObjective(NAME);
                if (objective != null) {
                    objective.unregister();
                }
                return null;
            });
            for (int i = 0; i < stands.length; i++) {
                final Location site = sites.get(i);
                final ArmorStand stand = stands[i];
                this.at(site, () -> {
                    site.getBlock().setType(Material.AIR);
                    stand.getLocation().add(0, 3, 0).getBlock().setType(Material.AIR);
                    stand.remove();
                    return null;
                });
            }
            this.at(far, () -> far.getWorld().removePluginChunkTicket(far.getBlockX() >> 4, far.getBlockZ() >> 4, this.plugin));
        }
    }

    private void tests(final List<Location> sites, final ArmorStand[] stands) throws Exception {
        this.test("functions: load runs once per reload", () -> {
            // 안전 모드에서는 월드마다 region 이 하나이고, 그 외에는 두 곳의 region 이 다르다
            same(mode.contains("safe"), this.at(sites.get(0), () -> Bukkit.isOwnedByCurrentRegion(sites.get(1))));
            this.reload();
            this.untilTrue(() -> this.sample().runs > 0);
            same(1, this.sample().loads);
            this.reload();
            this.untilTrue(() -> this.sample().loads > 1);
            Thread.sleep(300);
            same(2, this.sample().loads);
        });
        this.test("functions: tick runs once per server tick", () -> {
            // 서버가 밀리면 전역 틱 한 번에 게임 시간이 여러 틱 지나므로, 밀리지 않은 구간이 나올 때까지 잰다
            for (int i = 0; ; i++) {
                final Sample before = this.sample();
                Thread.sleep(2000);
                final Sample after = this.sample();
                final int ticked = after.ticks - before.ticks;
                check(ticked > 10, "only " + ticked + " ticks");
                same(ticked, after.runs - before.runs);
                same(ticked, after.bot - before.bot);
                final long time = after.time - before.time;
                if (time == ticked) {
                    return;
                }
                check(time > ticked && i < 10, "game time advanced by " + time + " in " + ticked + " ticks");
            }
        });
        this.test("functions: tick changes blocks in every region", () -> {
            for (int i = 0; i < stands.length; i++) {
                final Location fixed = sites.get(i), above = this.on(stands[i], stands[i]::getLocation).add(0, 3, 0);
                for (final var expected : java.util.Map.of(fixed, Material.GOLD_BLOCK, above, Material.EMERALD_BLOCK).entrySet()) {
                    final Location at = expected.getKey();
                    this.at(at, () -> {
                        final Block block = at.getBlock();
                        block.setType(Material.AIR);
                        return null;
                    });
                    this.until(expected.getValue(), () -> this.at(at, () -> at.getBlock().getType()));
                }
            }
        });
        this.test("functions: freeze and step", () -> {
            this.frozen(true);
            final Sample before = this.sample();
            Thread.sleep(1000);
            Sample now = this.sample();
            check(now.ticks > before.ticks + 5, "the global tick stopped");
            same(before.runs, now.runs);
            this.reload(); // 정지 중에는 load 도 기다린다
            Thread.sleep(300);
            same(before.loads, this.sample().loads);
            int runs = before.runs;
            for (final int steps : new int[] {1, 7, 20}) {
                check(this.global(() -> Bukkit.getServerTickManager().stepGameIfFrozen(steps)), "did not step");
                Thread.sleep(500 + steps * 50L);
                this.until(0, () -> Bukkit.getServerTickManager().getFrozenTicksToRun());
                now = this.sample();
                runs += steps;
                same(runs, now.runs);
                same(before.time + runs - before.runs, now.time);
                same(before.loads + 1, now.loads);
            }
            this.frozen(false);
            final int stopped = runs;
            this.untilTrue(() -> this.sample().runs > stopped + 5);
        });
    }
}
