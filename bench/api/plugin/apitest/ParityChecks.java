package apitest;

import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.server.level.ServerLevel;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** region 을 모르는 플러그인이 Paper 에서 하던 대로 해도 결과가 같은지 확인한다. */
final class ParityChecks extends Checks {

    ParityChecks(final JavaPlugin plugin) {
        super(plugin);
    }

    /** BukkitScheduler 의 동기 작업. 대부분의 플러그인이 월드를 사용하는 방법이다. */
    private <T> T sync(final Callable<T> code) throws Exception {
        return Bukkit.getScheduler().callSyncMethod(this.plugin, code).get(20, TimeUnit.SECONDS);
    }

    private <T> T async(final Callable<T> code) throws Exception {
        final CompletableFuture<T> result = new CompletableFuture<>();
        Bukkit.getScheduler().runTaskAsynchronously(this.plugin, () -> {
            try {
                result.complete(code.call());
            } catch (final Throwable thr) {
                result.completeExceptionally(thr);
            }
        });
        return result.get(20, TimeUnit.SECONDS);
    }

    interface Handler<E> {
        void on(E event) throws Exception;
    }

    /** 처리기의 예외를 돌려받는다. */
    private <E extends Event> void during(final Class<E> type, final Handler<E> handler, final Body body) throws Exception {
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        final Listener listener = new Listener() {
        };
        Bukkit.getPluginManager().registerEvent(type, listener, EventPriority.NORMAL, (ignored, event) -> {
            if (type.isInstance(event)) {
                try {
                    handler.on(type.cast(event));
                } catch (final Throwable thr) {
                    failure.compareAndSet(null, thr);
                }
            }
        }, this.plugin);
        try {
            body.run();
        } finally {
            HandlerList.unregisterAll(listener);
        }
        if (failure.get() != null) {
            throw new AssertionError("handler failed: " + failure.get(), failure.get());
        }
    }

    private void reconnect(final int index) throws Exception {
        final Player before = bot(index);
        this.ask(index, "reconnect");
        this.untilTrue(() -> bot(index) != null && bot(index) != before && bot(index).isConnected());
        this.ask(index, "forget");
    }

    /** Paper 에서 이벤트 처리기가 흔히 하는 일 */
    private static void touch(final Player player, final Material material) {
        final Location at = player.getLocation().add(0, 5, 0);
        at.getBlock().setType(material);
        same(material, at.getBlock().getType());
        at.getBlock().setType(Material.AIR);
        at.getWorld().dropItem(at, new ItemStack(Material.STICK)).remove();
        player.getNearbyEntities(8, 8, 8).size();
    }

    @Override
    void run() throws Exception {
        final Location home = bot(0).getLocation();
        final World world = home.getWorld();
        final World nether = Bukkit.getWorlds().stream().filter(other -> other.getEnvironment() == World.Environment.NETHER).findFirst().orElseThrow();
        final boolean parallel = mode.contains("parallel"); // parallel 플러그인은 region 을 직접 구분해야 한다

        this.test("sync future: returns values and null", () -> {
            same(42, this.sync(() -> 42));
            same(null, this.sync(() -> null));
        });

        this.test("sync future: preserves exception cause", () -> {
            final Exception cause = new Exception("expected checked failure");
            try {
                this.sync(() -> { throw cause; });
                throw new AssertionError("missing ExecutionException");
            } catch (final ExecutionException failure) {
                same(cause, failure.getCause());
            }
        });

        this.test("sync future: preserves assertion cause", () -> {
            final AssertionError cause = new AssertionError("expected sync assertion");
            final Future<Void> task = Bukkit.getScheduler().callSyncMethod(this.plugin, () -> { throw cause; });
            for (int i = 0; i < 2; i++) {
                try {
                    task.get(10, TimeUnit.SECONDS);
                    throw new AssertionError("assertion reported as success");
                } catch (final ExecutionException failure) {
                    same(cause, failure.getCause());
                    check(task.isDone() && !task.isCancelled(), "wrong failure state");
                }
            }
        });

        this.test("sync future: cancellation before execution", () -> {
            final AtomicInteger calls = new AtomicInteger();
            final Future<Integer> task = this.sync(() -> {
                final Future<Integer> pending = Bukkit.getScheduler().callSyncMethod(this.plugin, calls::incrementAndGet);
                check(pending.cancel(false), "not cancelled");
                return pending;
            });
            try {
                task.get(10, TimeUnit.SECONDS);
                throw new AssertionError("missing CancellationException");
            } catch (final CancellationException expected) {
                check(task.isDone() && task.isCancelled(), "wrong cancellation state");
            }
            same(0, this.sync(calls::get));
        });

        this.test("sync future: submillisecond timeout leaves task runnable", () -> {
            // A tick may finish between submitting the task and polling it.
            for (int attempt = 0; attempt < 3; attempt++) {
                final Future<Integer> task = Bukkit.getScheduler().callSyncMethod(this.plugin, () -> 42);
                try {
                    same(42, task.get(1, TimeUnit.NANOSECONDS));
                } catch (final TimeoutException expected) {
                    same(42, task.get(10, TimeUnit.SECONDS));
                    return;
                }
            }
            throw new AssertionError("no timeout while polling scheduled tasks");
        });

        this.test("chat: a listener waits for the main thread", () -> {
            final AtomicReference<Object> seen = new AtomicReference<>();
            this.during(AsyncPlayerChatEvent.class, event -> {
                check(event.isAsynchronous(), "not asynchronous");
                seen.set(Bukkit.getScheduler().callSyncMethod(this.plugin, () -> Bukkit.getOnlinePlayers().size()).get(10, TimeUnit.SECONDS));
            }, () -> {
                this.ask(0, "chat hello");
                this.until(2, seen::get);
            });
        });

        this.test("chat: a blocked listener does not stop the server", () -> {
            final CompletableFuture<Void> release = new CompletableFuture<>();
            final AtomicInteger chats = new AtomicInteger();
            this.during(AsyncPlayerChatEvent.class, event -> {
                chats.incrementAndGet();
                release.get(15, TimeUnit.SECONDS);
            }, () -> {
                try {
                    this.ask(0, "chat hello");
                    this.until(1, chats::get);
                    for (int i = 0; i < 10; i++) {
                        this.sync(() -> 1);
                        this.on(bot(0), () -> 1);
                    }
                } finally {
                    release.complete(null);
                }
            });
        });

        if (!parallel) {
            this.test("quit: a listener uses the world and changes the inventory", () -> {
                final AtomicInteger quits = new AtomicInteger();
                this.during(PlayerJoinEvent.class, event -> touch(event.getPlayer(), Material.GOLD_BLOCK), () -> this.during(PlayerQuitEvent.class, event -> {
                    touch(event.getPlayer(), Material.IRON_BLOCK);
                    event.getPlayer().getInventory().setItem(7, new ItemStack(Material.DIAMOND, 5 + quits.incrementAndGet()));
                }, () -> {
                    this.reconnect(0);
                    this.reconnect(0);
                }));
                same(2, quits.get());
                same(new ItemStack(Material.DIAMOND, 7), this.on(bot(0), () -> bot(0).getInventory().getItem(7)));
            });

            this.test("quit: a listener teleports the player to another world", () -> {
                final Location target = new Location(nether, 200.5, 100, 200.5);
                this.during(PlayerQuitEvent.class, event -> {
                    check(event.getPlayer().teleport(target), "refused");
                    same(nether, event.getPlayer().getWorld());
                }, () -> this.reconnect(0));
                try {
                    same(nether, bot(0).getWorld());
                    check(this.on(bot(0), () -> bot(0).getLocation().distance(target)) < 60, "at " + bot(0).getLocation());
                } finally {
                    this.teleport(bot(0), home);
                }
            });

            this.test("respawn: a listener uses blocks at the target", () -> {
                final Player player = bot(1);
                final Location back = player.getLocation(), target = home.clone().add(9000, 0, 0);
                this.during(PlayerRespawnEvent.class, event -> {
                    event.setRespawnLocation(target);
                    check(target.clone().subtract(0, 1, 0).getBlock().getType().isSolid(), "no ground");
                    target.clone().add(0, 4, 0).getBlock().setType(Material.EMERALD_BLOCK);
                }, () -> {
                    this.on(player, () -> {
                        player.setHealth(0.0);
                        return null;
                    });
                    this.untilTrue(() -> this.on(player, () -> {
                        if (player.isDead()) player.spigot().respawn();
                        return !player.isDead();
                    }));
                });
                this.untilTrue(() -> this.on(player, () -> player.getLocation().distance(target) < 3));
                same(Material.EMERALD_BLOCK, this.at(target, () -> target.clone().add(0, 4, 0).getBlock().getType()));
                this.teleport(player, back);
            });

            this.test("sync task: chunks that are not loaded", () -> {
                for (int i = 1; i <= 5; i++) {
                    final Location at = home.clone().add(-20000 - 1000 * i, 10, 0);
                    this.sync(() -> {
                        same(Material.AIR, at.getBlock().getType());
                        at.getBlock().setType(Material.STONE);
                        same(Material.STONE, at.getBlock().getType());
                        return null;
                    });
                }
            });

            this.test("sync task: adding a detached entity loads its chunk", () -> {
                final Location at = home.clone().add(-17321, 5, -17001);
                this.sync(() -> {
                    final ArmorStand stand = world.createEntity(at, ArmorStand.class);
                    check(!stand.isValid(), "tracked before add");
                    check(!world.isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4), "chunk already loaded");
                    try {
                        world.addEntity(stand);
                        check(stand.isValid(), "not tracked after add");
                        check(world.getNearbyEntities(at, 2, 2, 2).contains(stand), "missing after add");
                    } finally {
                        stand.remove();
                    }
                    check(!stand.isValid() && !world.getNearbyEntities(at, 2, 2, 2).contains(stand), "still tracked");
                    return null;
                });
            });

            this.test("sync task: entities show changes at once", () -> {
                final Location at = home.clone().add(12000, 5, 0), other = home.clone().add(15000, 5, 0);
                this.sync(() -> {
                    final Zombie zombie = world.spawn(at, Zombie.class);
                    check(zombie.isValid(), "not tracked after spawn");
                    zombie.setHealth(7);
                    near(7, zombie.getHealth());
                    check(zombie.teleport(other), "refused");
                    near(other.getX(), zombie.getLocation().getX());
                    check(zombie.isValid() && other.getWorld().getNearbyEntities(other, 2, 2, 2).contains(zombie), "not at the target");
                    check(at.getWorld().getNearbyEntities(at, 2, 2, 2).stream().noneMatch(Zombie.class::isInstance), "still at the start");
                    check(zombie.teleport(new Location(nether, 0.5, 90, 0.5)), "refused");
                    same(nether, zombie.getWorld());
                    zombie.remove();
                    check(!zombie.isValid(), "still valid");
                    return null;
                });
            });

            this.test("async task: read blocks", () -> {
                final Location loaded = home.clone().subtract(0, 1, 0), missing = home.clone().add(-40000, -1, 0);
                check(this.async(() -> loaded.getBlock().getType()).isSolid(), "loaded chunk");
                check(this.async(() -> missing.getBlock().getType()).isSolid(), "chunk that is not loaded");
            });

            this.test("async task: entities of a chunk", () ->
                check(this.async(() -> List.of(home.getChunk().getEntities()).contains(bot(0))), "the player is missing"));

            this.test("commands: later ones see the result of earlier ones", () -> {
                final Location target = home.clone().add(0, 0, 7000).toBlockLocation();
                final String name = bot(0).getName(), at = target.getBlockX() + " " + target.getBlockY() + " " + target.getBlockZ();
                this.commands(target, List.of("minecraft:tp " + name + " " + at,
                    "minecraft:execute at " + name + " run setblock ~ ~4 ~ minecraft:gold_block",
                    "minecraft:summon minecraft:armor_stand " + at + " {Tags:[\"parity\"],NoGravity:1b}",
                    "minecraft:execute at @e[tag=parity] run setblock ~ ~6 ~ minecraft:iron_block",
                    "minecraft:setblock " + target.getBlockX() + " " + (target.getBlockY() + 8) + " " + target.getBlockZ() + " minecraft:stone",
                    "minecraft:execute if block " + target.getBlockX() + " " + (target.getBlockY() + 8) + " " + target.getBlockZ() + " minecraft:stone run setblock "
                        + target.getBlockX() + " " + (target.getBlockY() + 8) + " " + target.getBlockZ() + " minecraft:diamond_block",
                    "minecraft:kill @e[tag=parity]"), false);
                this.teleport(bot(0), home);
            });

            this.test("functions: later lines see the result of earlier ones", () -> {
                final Location target = home.clone().add(0, 0, -7000).toBlockLocation();
                final String name = bot(0).getName(), at = target.getBlockX() + " " + target.getBlockY() + " " + target.getBlockZ();
                final String up = target.getBlockX() + " " + (target.getBlockY() + 8) + " " + target.getBlockZ();
                this.commands(target, List.of("tp " + name + " " + at,
                    "execute at " + name + " run setblock ~ ~4 ~ minecraft:gold_block",
                    "summon minecraft:armor_stand " + at + " {Tags:[\"parity\"],NoGravity:1b}",
                    "execute at @e[tag=parity] run setblock ~ ~6 ~ minecraft:iron_block",
                    "setblock " + up + " minecraft:stone",
                    "execute if block " + up + " minecraft:stone run setblock " + up + " minecraft:diamond_block",
                    "kill @e[tag=parity]"), true);
                this.teleport(bot(0), home);
            });

            this.test("worlds: a listener of an unload creates another world", () -> {
                final World first = this.sync(() -> Bukkit.createWorld(new WorldCreator("apinested1").generateStructures(false)));
                final AtomicReference<World> second = new AtomicReference<>();
                this.during(WorldUnloadEvent.class, event -> {
                    if (event.getWorld() == first) {
                        second.set(Bukkit.createWorld(new WorldCreator("apinested2").generateStructures(false)));
                    }
                }, () -> check(this.sync(() -> Bukkit.unloadWorld(first, false)), "not unloaded"));
                check(second.get() != null && Bukkit.getWorld("apinested1") == null, "wrong worlds");
                check(this.sync(() -> Bukkit.unloadWorld(second.get(), false)), "the second was not unloaded");
            });
        }

        this.test("drops: luck of a player in another region", () -> {
            final Player player = bot(0);
            final Location far = home.clone().add(0, 5, 15000);
            far.getWorld().getChunkAtAsync(far).get(15, TimeUnit.SECONDS);
            this.at(far, () -> world.addPluginChunkTicket(far.getBlockX() >> 4, far.getBlockZ() >> 4, this.plugin));
            final AtomicInteger changes = new AtomicInteger();
            final var changing = player.getScheduler().runAtFixedRate(this.plugin, task -> {
                final var luck = player.getAttribute(Attribute.LUCK);
                for (int round = 0; round < 40; round++) {
                    for (int i = 0; i < 40; i++) {
                        luck.addTransientModifier(new AttributeModifier(new NamespacedKey("apitest", "luck" + i), 1, AttributeModifier.Operation.values()[i % 3], EquipmentSlotGroup.ANY));
                    }
                    luck.getValue();
                    for (int i = 0; i < 40; i++) {
                        luck.removeModifier(new NamespacedKey("apitest", "luck" + i));
                    }
                }
                changes.incrementAndGet();
            }, null, 1L, 1L);
            try {
                for (int i = 0; i < 100; i++) {
                    this.at(far, () -> {
                        for (int j = 0; j < 20; j++) {
                            final Zombie zombie = world.spawn(far, Zombie.class);
                            final var handle = (net.minecraft.world.entity.LivingEntity) ((CraftEntity) zombie).getHandle();
                            handle.setLastHurtByPlayer(((org.bukkit.craftbukkit.entity.CraftPlayer) player).getHandle(), 100);
                            handle.kill(((CraftWorld) world).getHandle());
                            zombie.remove();
                        }
                        far.getWorld().getNearbyEntities(far, 5, 5, 5).forEach(entity -> {
                            if (!(entity instanceof Player)) entity.remove();
                        });
                        return null;
                    });
                }
            } finally {
                changing.cancel();
                this.at(far, () -> world.removePluginChunkTicket(far.getBlockX() >> 4, far.getBlockZ() >> 4, this.plugin));
            }
            check(changes.get() > 20, "only " + changes.get() + " changes");
            near(0, this.on(player, () -> player.getAttribute(Attribute.LUCK).getValue()));
        });

        this.test("portal: a falling block is not duplicated", () -> {
            final Location at = home.clone().add(40, 3, 40).toBlockLocation();
            final World end = Bukkit.getWorlds().stream().filter(other -> other.getEnvironment() == World.Environment.THE_END).findFirst().orElseThrow();
            final Location platform = new Location(end, 100.5, 50, 0.5);
            end.getChunkAtAsync(platform).get(15, TimeUnit.SECONDS);
            this.at(platform, () -> end.addPluginChunkTicket(6, 0, this.plugin));
            this.at(at, () -> {
                at.getBlock().getRelative(0, -1, 0).setType(Material.STONE);
                at.getBlock().setType(Material.END_PORTAL);
                return world.spawn(at.clone().add(0.5, 3, 0.5), FallingBlock.class, block -> block.setBlockData(Material.SAND.createBlockData()));
            });
            Thread.sleep(5000);
            final int here = this.at(at, () -> count(at)), there = this.at(platform, () -> count(platform));
            this.at(at, () -> {
                at.getBlock().setType(Material.AIR);
                at.getBlock().getRelative(0, -1, 0).setType(Material.AIR);
                return null;
            });
            this.at(platform, () -> end.removePluginChunkTicket(6, 0, this.plugin));
            same("0 1", here + " " + there);
        });

        this.test("memory: players who left are released", () -> {
            // 몹은 마지막으로 자신을 공격한 플레이어를 기억한다(바닐라와 같음)
            this.on(bot(1), () -> {
                bot(1).getNearbyEntities(100, 300, 100).stream().filter(entity -> !(entity instanceof Player)).forEach(Entity::remove);
                return null;
            });
            final List<WeakReference<Object>> gone = new java.util.ArrayList<>();
            for (int i = 0; i < 3; i++) {
                gone.addAll(references(bot(1)));
                this.reconnect(1);
            }
            this.released(gone);
        });

        this.test("memory: unloaded worlds are released", () -> {
            final List<WeakReference<Object>> gone = new java.util.ArrayList<>();
            for (int i = 0; i < 2; i++) {
                gone.add(this.createAndUnload("apimemory" + i));
            }
            this.released(gone);
        });

        this.test("ticks: regular intervals", () -> {
            final long[] times = new long[121];
            final AtomicInteger next = new AtomicInteger();
            final var task = bot(0).getScheduler().runAtFixedRate(this.plugin, ignored -> {
                if (next.get() < times.length) times[next.getAndIncrement()] = System.nanoTime();
            }, null, 1L, 1L);
            this.untilTrue(() -> next.get() == times.length);
            task.cancel();
            final double[] gaps = new double[times.length - 1];
            for (int i = 0; i < gaps.length; i++) gaps[i] = (times[i + 1] - times[i]) / 1e6;
            java.util.Arrays.sort(gaps);
            this.plugin.getLogger().info("APITEST info tick interval p5 " + Math.round(gaps[6] * 10) / 10.0 + " median " + Math.round(gaps[60] * 10) / 10.0 + " p95 " + Math.round(gaps[113] * 10) / 10.0 + " max " + Math.round(gaps[119] * 10) / 10.0);
            check(gaps[60] > 48 && gaps[60] < 52, "median " + gaps[60]);
        });
        this.teleport(bot(0), home);
    }

    /** 한 동기 작업에서 차례로 실행하거나 데이터 팩의 함수로 실행한다. */
    private void commands(final Location target, final List<String> lines, final boolean function) throws Exception {
        final Path pack = Bukkit.getWorldContainer().toPath().resolve("world/datapacks/apiparity");
        if (function) {
            Files.createDirectories(pack.resolve("data/apiparity/function"));
            Files.writeString(pack.resolve("pack.mcmeta"), "{\"pack\": {\"description\": \"Blast API test\", \"min_format\": 121, \"max_format\": 121}}");
            Files.writeString(pack.resolve("data/apiparity/function/lines.mcfunction"), String.join("\n", lines) + "\n");
            final AtomicInteger reloads = new AtomicInteger();
            this.during(io.papermc.paper.event.server.ServerResourcesReloadedEvent.class, event -> reloads.incrementAndGet(), () -> {
                this.sync(() -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "minecraft:reload"));
                this.until(1, reloads::get);
            });
        }
        try {
            this.sync(() -> {
                for (final String line : function ? List.of("minecraft:function apiparity:lines") : lines) {
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), line);
                }
                return null;
            });
            Thread.sleep(1500);
            same("GOLD_BLOCK IRON_BLOCK DIAMOND_BLOCK", this.at(target, () -> target.clone().add(0, 4, 0).getBlock().getType() + " "
                + target.clone().add(0, 6, 0).getBlock().getType() + " " + target.clone().add(0, 8, 0).getBlock().getType()));
        } finally {
            if (function) {
                try (var files = Files.walk(pack)) {
                    for (final Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
                }
            }
        }
    }

    private static int count(final Location at) {
        int found = 0;
        for (int x = -4; x <= 4; x++) for (int y = -6; y <= 6; y++) for (int z = -4; z <= 4; z++) {
            if (at.getBlock().getRelative(x, y, z).getType() == Material.SAND) found++;
        }
        for (final Entity entity : at.getWorld().getNearbyEntities(at, 8, 60, 8)) {
            if (entity instanceof FallingBlock || entity instanceof final Item item && item.getItemStack().getType() == Material.SAND) found++;
        }
        return found;
    }

    // 지역 변수가 참조를 붙들지 않도록 메서드를 나눈다
    private static List<WeakReference<Object>> references(final Player player) {
        return List.of(new WeakReference<>(player), new WeakReference<>(((org.bukkit.craftbukkit.entity.CraftPlayer) player).getHandle()));
    }

    private WeakReference<Object> createAndUnload(final String name) throws Exception {
        final World created = this.global(() -> Bukkit.createWorld(new WorldCreator(name).generateStructures(false)));
        final Location spawn = created.getSpawnLocation();
        created.getChunkAtAsync(spawn).get(15, TimeUnit.SECONDS);
        final ServerLevel level = ((CraftWorld) created).getHandle();
        check(this.global(() -> Bukkit.unloadWorld(created, false)), "not unloaded");
        return new WeakReference<>(level);
    }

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

    private void released(final List<WeakReference<Object>> gone) throws Exception {
        for (int i = 0; i < 20 && gone.stream().anyMatch(reference -> reference.get() != null); i++) {
            Thread.sleep(500);
            System.gc();
        }
        final List<String> left = gone.stream().map(WeakReference::get).filter(java.util.Objects::nonNull).map(object -> object.getClass().getSimpleName()).toList();
        check(left.isEmpty(), "still in memory: " + left);
    }
}
