package apitest;

import blast.api.BlastApi;
import blast.api.Cause;
import blast.api.ChunkAccess;
import blast.api.EventCause;
import blast.api.Menus;
import blast.api.ModBridge;
import blast.api.RegionInfo;
import blast.api.Registration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.text.Component;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ContainerInput;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.BlockFace;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** RegionTasks, RegionInfo, ChunkAccess, ModBridge, Menus */
final class ToolChecks extends Checks {

    ToolChecks(final JavaPlugin plugin) {
        super(plugin);
    }

    private static <T> T await(final CompletableFuture<T> future) throws Exception {
        return future.get(15, TimeUnit.SECONDS);
    }

    private static Throwable failure(final CompletableFuture<?> future) throws Exception {
        try {
            await(future);
        } catch (final ExecutionException ex) {
            return ex.getCause();
        } catch (final CancellationException ex) {
            return ex;
        }
        throw new AssertionError("no exception");
    }

    @Override
    void run() throws Exception {
        final BlastApi api = BlastApi.of(this.plugin);
        final Location home = bot(0).getLocation(), far = home.clone().add(20000, 0, 0);
        this.tasks(api, home, far);
        this.chunks(api, home, far);
        this.mods(api, home.clone().add(-4, 0, -4).toBlockLocation());
        this.menus(api);
    }

    private void tasks(final BlastApi api, final Location home, final Location far) throws Exception {
        final RegionInfo regions = api.regions();
        this.test("tasks: location", () -> {
            check(!regions.isOwned(home) && !regions.isOwned(far), "owned");
            same(true, await(api.tasks().call(home, () -> regions.isOwned(home))));
            same(true, await(api.tasks().call(far, () -> regions.isOwned(far))));
            // 이미 담당하는 곳이면 바로 실행한다
            same("ab", await(api.tasks().call(home, () -> {
                final StringBuilder order = new StringBuilder();
                api.tasks().run(home, () -> order.append('a')).join();
                return order.append('b').toString();
            })));
            final long start = System.nanoTime();
            await(api.tasks().runLater(home, 10, () -> { }));
            check(System.nanoTime() - start > 350_000_000L, "too early");
        });
        this.test("regions: center", () -> {
            try (final var chunks = await(api.chunks().load(far, 3, blast.api.ChunkAccess.Priority.HIGH))) {
                final RegionInfo.Region region = regions.at(far).orElseThrow();
                if (regions.at(home).orElseThrow().id() != region.id()) { // 안전 모드에서는 region 이 하나다
                    check(Math.abs(region.centerChunkX() - (far.getBlockX() >> 4)) <= 1 && Math.abs(region.centerChunkZ() - (far.getBlockZ() >> 4)) <= 1, region.toString());
                }
            }
        });
        this.test("tasks: wait on a ticking thread", () -> {
            final Throwable error = failure(api.tasks().run(home, () -> api.tasks().runLater(home, 5, () -> { }).thenApply(done -> 1).join()));
            check(error instanceof IllegalStateException && error.getMessage().contains("thenAccept"), error);
        });
        this.test("tasks: exceptions and cause", () -> {
            check(failure(api.tasks().run(far, () -> {
                throw new IllegalArgumentException("expected");
            })) instanceof IllegalArgumentException, "exception");
            final EventCause cause = await(api.tasks().call(far, () -> EventCause.current()));
            same("unknown", cause.toString()); // 질문한 플러그인 자신은 제외한다
        });
        this.test("tasks: entity", () -> {
            final Zombie zombie = await(api.tasks().call(home, () -> home.getWorld().spawn(home, Zombie.class, mob -> {
                mob.leaveVehicle(); // 드물게 닭을 타고 나오면 순간이동할 수 없다
                mob.setAI(false);
                mob.setRemoveWhenFarAway(false);
            })));
            final AtomicInteger runs = new AtomicInteger(), removed = new AtomicInteger();
            final Registration repeated = api.tasks().repeat(zombie, 1, 2, runs::incrementAndGet, removed::incrementAndGet);
            final AtomicInteger other = new AtomicInteger();
            final Registration cancelled = api.tasks().repeat(zombie, 1, 1, other::incrementAndGet);
            this.untilTrue(() -> runs.get() > 3);
            // 청크가 언로드되면 엔티티의 작업도 취소된다
            await(api.tasks().run(far, () -> far.getWorld().addPluginChunkTicket(far.getBlockX() >> 4, far.getBlockZ() >> 4, this.plugin)));
            this.teleport(zombie, far); // 다른 region 으로 이동해도 따라간다
            final int before = runs.get();
            this.untilTrue(() -> runs.get() > before + 3);
            same(true, await(api.tasks().call(zombie, () -> regions.isOwned(far))));
            cancelled.cancel();
            Thread.sleep(150);
            final int stopped = other.get();
            final CompletableFuture<Void> late = api.tasks().runLater(zombie, 200, () -> { });
            await(api.tasks().run(zombie, zombie::remove));
            check(failure(late) instanceof CancellationException, "not cancelled");
            check(failure(api.tasks().run(zombie, () -> { })) instanceof CancellationException, "not cancelled");
            this.until(1, removed::get);
            same(stopped, other.get());
            repeated.cancel();
            await(api.tasks().run(far, () -> far.getWorld().removePluginChunkTicket(far.getBlockX() >> 4, far.getBlockZ() >> 4, this.plugin)));
        });
        this.test("tasks: repeat and global", () -> {
            final AtomicInteger runs = new AtomicInteger();
            final Registration repeated = api.tasks().repeat(home, 1, 1, runs::incrementAndGet);
            this.untilTrue(() -> runs.get() > 5);
            repeated.cancel();
            Thread.sleep(150);
            final int stopped = runs.get();
            Thread.sleep(200);
            same(stopped, runs.get());
            same(true, await(api.tasks().callGlobal(org.bukkit.Bukkit::isGlobalTickThread)));
        });
        this.test("regions", () -> {
            final RegionInfo.Region region = regions.at(home).orElseThrow();
            check(region.players() == 2 && region.chunks() > 50 && region.tps() > 15 && region.tps() < 21 && region.tickMillis() < 50, region);
            check(regions.in(home.getWorld()).contains(regions.at(home).orElseThrow()) || regions.in(home.getWorld()).stream().anyMatch(other -> other.id() == region.id()), "list");
            check(regions.at(home.clone().add(500000, 0, 0)).isEmpty() || mode.equals("api-safe"), "region without chunks");
        });
    }

    private void chunks(final BlastApi api, final Location home, final Location far) throws Exception {
        final org.bukkit.World world = home.getWorld();
        this.test("chunks: load and release", () -> {
            final Location place = far.clone().add(0, 0, 8000);
            final int x = place.getBlockX() >> 4, z = place.getBlockZ() >> 4;
            check(!world.isChunkLoaded(x, z), "loaded already");
            final ChunkAccess.Chunks chunks = await(api.chunks().load(place, 2, ChunkAccess.Priority.HIGH));
            same(25, chunks.positions().size());
            same(new ChunkAccess.Position(x, z), chunks.positions().iterator().next());
            Thread.sleep(1500); // 사용하는 동안은 유지된다
            final AtomicInteger count = new AtomicInteger();
            await(chunks.forEach(chunk -> {
                check(api.regions().isOwned(world, chunk.getX(), chunk.getZ()) && chunk.isLoaded(), "not owned");
                check(chunk.getBlock(3, -60, 3).getType() != Material.AIR || chunk.getBlock(3, -61, 3).getType() != Material.AIR, "empty chunk");
                count.incrementAndGet();
            }));
            same(25, count.get());
            check(failure(chunks.forEach(chunk -> {
                throw new IllegalArgumentException("expected");
            })) instanceof IllegalArgumentException, "exception");
            chunks.close();
            chunks.close();
            check(chunks.isClosed(), "open");
            try {
                chunks.forEach(chunk -> { });
                check(false, "used after close");
            } catch (final IllegalStateException expected) {
                // 해제한 뒤에는 사용할 수 없다
            }
            this.until(false, () -> world.isChunkLoaded(x, z));
        });
        this.test("chunks: several regions and cancel", () -> {
            final ChunkAccess.Position one = ChunkAccess.Position.of(far.clone().add(0, 0, -9000)), two = ChunkAccess.Position.of(far.clone().add(9000, 0, -9000));
            try (final ChunkAccess.Chunks chunks = await(api.chunks().load(world, List.of(one, two), ChunkAccess.Priority.URGENT))) {
                await(chunks.forEach(chunk -> check(chunk.isLoaded(), "not loaded")));
            }
            this.until(false, () -> world.isChunkLoaded(one.x(), one.z()) || world.isChunkLoaded(two.x(), two.z()));
            final Location place = far.clone().add(0, 0, 15000);
            final CompletableFuture<ChunkAccess.Chunks> loading = api.chunks().load(place, 5, ChunkAccess.Priority.LOW);
            loading.cancel(false);
            this.until(false, () -> world.isChunkLoaded(place.getBlockX() >> 4, place.getBlockZ() >> 4));
        });
        final var scheduler = ((org.bukkit.craftbukkit.CraftWorld) world).getHandle().moonrise$getChunkTaskScheduler();
        final var manager = scheduler.chunkHolderManager;
        final var field = api.chunks().getClass().getDeclaredField("HOLD");
        field.setAccessible(true);
        final Object hold = field.get(null);
        final java.util.function.Function<ChunkAccess.Position, List<?>> tickets = pos -> manager.getTicketsAt(pos.x(), pos.z())
            .stream().filter(ticket -> ticket.getType() == hold).map(ticket -> ticket.moonrise$getIdentifier()).toList();

        this.test("chunks: partial acquisition", () -> {
            final var pos = ChunkAccess.Position.of(far);
            try {
                api.chunks().load(world, java.util.Arrays.asList(pos, null), ChunkAccess.Priority.NORMAL);
                throw new AssertionError("invalid position accepted");
            } catch (final NullPointerException expected) {
                same(List.of(), tickets.apply(pos));
            }
        });
        this.test("chunks: scheduler rejection after first request", () -> {
            final var first = ChunkAccess.Position.of(far.clone().add(0, 0, 5000));
            final var local = ChunkAccess.Position.of(home);
            this.at(home, () -> {
                // The remote request queues first. Moonrise rejects recursive scheduling of the local chunk.
                final int radius = ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkTaskScheduler.getAccessRadius(net.minecraft.world.level.chunk.status.ChunkStatus.FULL);
                final var lock = scheduler.schedulingLockArea.lock(local.x(), local.z(), radius);
                try {
                    api.chunks().load(world, List.of(first, local), ChunkAccess.Priority.NORMAL);
                    throw new AssertionError("recursive scheduling accepted");
                } catch (final IllegalStateException expected) {
                    check(expected.getMessage().contains("recursively"), expected);
                } finally {
                    scheduler.schedulingLockArea.unlock(lock);
                }
                return null;
            });
            same(List.of(), tickets.apply(first));
            same(List.of(), tickets.apply(local));
        });
        this.test("chunks: disable during acquisition preserves other owner", () -> {
            final var second = org.bukkit.Bukkit.getPluginManager().getPlugin("ApiSecond");
            final var access = BlastApi.of(second).chunks();
            final var shared = ChunkAccess.Position.of(far.clone().add(0, 0, 6000));
            final var blocked = ChunkAccess.Position.of(far.clone().add(0, 0, 12000));
            try (var keep = await(api.chunks().load(world, List.of(shared), ChunkAccess.Priority.NORMAL))) {
                final var original = tickets.apply(shared);
                same(1, original.size());
                // Only the test worker holds this distant lock. Never wait on a ticking thread.
                final var lock = manager.ticketLockArea.lock(blocked.x(), blocked.z());
                final CompletableFuture<?> request;
                try {
                    request = CompletableFuture.supplyAsync(() -> access.load(world, List.of(shared, blocked), ChunkAccess.Priority.NORMAL));
                    this.until(2, () -> tickets.apply(shared).size());
                    await(api.tasks().runGlobal(() -> org.bukkit.Bukkit.getPluginManager().disablePlugin(second)));
                } finally {
                    manager.ticketLockArea.unlock(lock);
                }
                check(failure(request) instanceof IllegalStateException, "disabled owner accepted");
                same(original, tickets.apply(shared));
                same(List.of(), tickets.apply(blocked));
                check(!keep.isClosed(), "other owner was closed");
            } finally {
                if (!second.isEnabled()) {
                    await(api.tasks().runGlobal(() -> org.bukkit.Bukkit.getPluginManager().enablePlugin(second)));
                }
            }
            same(List.of(), tickets.apply(shared));
        });
        this.test("chunks: concurrent close and cancel", () -> {
            final var pos = ChunkAccess.Position.of(far.clone().add(0, 0, 18000));
            final var request = api.chunks().load(world, List.of(pos), ChunkAccess.Priority.LOW);
            final Runnable cancelOrClose = () -> {
                if (!request.cancel(false)) request.join().close();
            };
            await(CompletableFuture.allOf(CompletableFuture.runAsync(cancelOrClose), CompletableFuture.runAsync(cancelOrClose)));
            same(List.of(), tickets.apply(pos));
        });
    }

    private void mods(final BlastApi api, final Location at) throws Exception {
        final ModBridge mods = api.mods();
        this.test("mods: registries", () -> {
            check(mods.isLoaded("neoforge") && !mods.isLoaded("missing") && mods.mods().contains("minecraft"), mods.mods());
            check(mods.version("neoforge").orElseThrow().startsWith("26.3"), mods.version("neoforge"));
            check(mods.items().contains(NamespacedKey.minecraft("diamond")) && mods.blocks().size() > 900 && mods.entities().size() > 100, "registries");
            final ItemStack item = mods.item(NamespacedKey.minecraft("diamond"), 5);
            check(item.getType() == Material.DIAMOND && item.getAmount() == 5, item);
            same(NamespacedKey.minecraft("diamond"), mods.id(item));
            same(NamespacedKey.minecraft("oak_log"), mods.id(mods.block("oak_log[axis=x]")));
            try {
                mods.item(new NamespacedKey("missing", "item"), 1);
                check(false, "unknown item");
            } catch (final IllegalArgumentException expected) {
                // 없는 아이템
            }
            final var entity = await(api.tasks().call(at, () -> mods.spawn(NamespacedKey.minecraft("pig"), at).orElseThrow()));
            same(NamespacedKey.minecraft("pig"), mods.id(entity));
            await(api.tasks().run(entity, entity::remove));
        });
        this.test("mods: storages", () -> await(api.tasks().run(at, () -> {
            at.getBlock().setType(Material.CHEST);
            final ModBridge.Items chest = mods.items(at.getBlock(), BlockFace.UP).orElseThrow();
            same(27, chest.slots());
            final ItemStack stone = new ItemStack(Material.STONE, 40);
            same(40, chest.insert(stone, true));
            check(chest.item(0) == null, "simulated insert changed the chest");
            same(40, chest.insert(stone, false));
            same(40, chest.insert(stone, false));
            same(64, chest.item(0).getAmount());
            same(new ItemStack(Material.STONE, 16), ((org.bukkit.block.Chest) at.getBlock().getState()).getBlockInventory().getItem(1));
            same(70, chest.extract(new ItemStack(Material.STONE, 70), false));
            same(10, chest.extract(new ItemStack(Material.STONE, 70), true));
            same(10, chest.extract(1, 64, false) + chest.extract(0, 64, false));
            at.getBlock().setType(Material.CAULDRON);
            final ModBridge.Fluids cauldron = mods.fluids(at.getBlock(), null).orElseThrow();
            final NamespacedKey water = NamespacedKey.minecraft("water");
            same(1000, cauldron.insert(water, 1000, false));
            same(Material.WATER_CAULDRON, at.getBlock().getType());
            check(water.equals(cauldron.fluid(0)) && cauldron.amount(0) == 1000 && cauldron.capacity(0, water) == 1000, "cauldron");
            at.getBlock().setType(Material.STONE);
            check(mods.items(at.getBlock(), null).isEmpty() && mods.energy(at.getBlock(), null).isEmpty(), "stone has a storage");
            final ItemStack bucket = new ItemStack(Material.WATER_BUCKET);
            same(water, mods.fluids(bucket).orElseThrow().fluid(0));
            final ItemStack box = new ItemStack(Material.SHULKER_BOX);
            same(40, mods.items(box).orElseThrow().insert(stone, false));
            same(40, mods.items(box).orElseThrow().item(0).getAmount());
        })));
        this.test("mods: wrong region", () -> {
            try {
                mods.items(at.getBlock(), null);
                check(false, "no exception");
            } catch (final IllegalStateException expected) {
                check(expected.getMessage().contains("RegionTasks"), expected);
            }
        });
    }

    private void menus(final BlastApi api) throws Exception {
        final Player player = bot(0);
        final List<String> clicks = new CopyOnWriteArrayList<>();
        final AtomicInteger closed = new AtomicInteger();
        this.test("menus: chest", () -> {
            final Menus.Menu menu = api.menus().chest(Component.text("BlastMenu"), 3)
                .button(10, new ItemStack(Material.DIAMOND), click -> clicks.add(click.slot() + " " + click.type() + " " + click.player().getName() + " " + api.regions().isOwned(click.player())))
                .item(11, new ItemStack(Material.STONE))
                .onClose(viewer -> closed.incrementAndGet());
            menu.open(player);
            menu.open(bot(1));
            this.untilTrue(() -> this.ask(0, "menu").contains("BlastMenu") && this.ask(1, "menu").contains("BlastMenu"));
            this.until(2, () -> menu.viewers().size());
            this.ask(0, "click 10 0 0");
            this.ask(0, "click 10 1 1");
            this.ask(0, "click 11 0 0");
            this.ask(0, "click 12 0 0");
            this.ask(1, "click 10 0 0");
            this.until(3, clicks::size);
            check(clicks.contains("10 LEFT Bot00 true") && clicks.contains("10 SHIFT_RIGHT Bot00 true") && clicks.contains("10 LEFT Bot01 true"), clicks);
            same(true, await(api.tasks().call(player, () -> player.getItemOnCursor().isEmpty())));
            menu.button(12, new ItemStack(Material.GOLD_INGOT), click -> clicks.add("new"));
            this.until(Material.GOLD_INGOT, () -> await(api.tasks().call(player, () -> {
                final ItemStack shown = player.getOpenInventory().getTopInventory().getItem(12);
                return shown == null ? null : shown.getType();
            })));
            this.ask(0, "close");
            this.until(1, closed::get);
            menu.close(bot(1));
            this.untilTrue(() -> this.ask(1, "menu").equals("none"));
            this.until(2, closed::get);
            same(0, menu.viewers().size());
        });
        this.test("menus: open from a click and reconnect", () -> {
            final AtomicInteger left = new AtomicInteger();
            final Menus.Menu second = api.menus().chest(Component.text("SecondMenu"), 1).onClose(viewer -> left.incrementAndGet());
            final Menus.Menu first = api.menus().chest(Component.text("FirstMenu"), 1).button(0, new ItemStack(Material.ARROW), click -> second.open(click.player()));
            first.open(player);
            this.untilTrue(() -> this.ask(0, "menu").contains("FirstMenu"));
            this.ask(0, "click 0 0 0");
            this.untilTrue(() -> this.ask(0, "menu").contains("SecondMenu"));
            this.until(1, () -> second.viewers().size());
            same(0, first.viewers().size());
            this.ask(0, "reconnect");
            this.until(1, left::get);
            this.untilTrue(() -> bot(0) != null && bot(0) != player && bot(0).isConnected());
            this.ask(0, "forget");
        });
        final Player joined = bot(0);
        this.test("menus: pages", () -> {
            final List<Menus.Button> buttons = new ArrayList<>();
            for (int i = 0; i < 25; i++) {
                final int number = i;
                buttons.add(new Menus.Button(new ItemStack(Material.PAPER, i + 1), click -> clicks.add("page " + number)));
            }
            final Menus.PagedMenu menu = api.menus().paged(Component.text("Pages"), 2).content(buttons);
            same(3, menu.pages());
            menu.open(joined);
            this.untilTrue(() -> this.ask(0, "menu").contains("Pages")); // 봇이 메뉴 번호를 받기 전에 보낸 클릭은 서버가 무시한다
            same(Optional.of(0), menu.page(joined));
            this.ask(0, "click 9 0 0"); // 첫 페이지에는 이전 단추가 없다
            this.ask(0, "click 17 0 0");
            this.until(Optional.of(1), () -> menu.page(joined));
            this.ask(0, "click 17 0 0");
            this.until(Optional.of(2), () -> menu.page(joined));
            clicks.clear();
            this.ask(0, "click 6 0 0");
            this.until(List.of("page 24"), () -> clicks);
            menu.content(buttons.subList(0, 3));
            same(Optional.of(0), menu.page(joined));
            menu.close(joined);
            this.until(Optional.empty(), () -> menu.page(joined));
        });
        this.test("menus: text", () -> {
            final AtomicBoolean checked = new AtomicBoolean();
            final CompletableFuture<Optional<String>> input = api.menus().input(joined, Component.text("Question"), "start", text -> {
                checked.set(true);
                return text.equals("wrong") ? Component.text("no") : null;
            });
            this.untilTrue(() -> this.ask(0, "menu").contains("Question"));
            this.ask(0, "rename wrong");
            this.ask(0, "click 2 0 0");
            Thread.sleep(300);
            check(!input.isDone() && checked.get(), "a wrong text was accepted");
            this.ask(0, "rename right");
            this.ask(0, "click 2 0 0");
            same(Optional.of("right"), await(input));
            this.untilTrue(() -> this.ask(0, "menu").equals("none"));
            final CompletableFuture<Optional<String>> closedInput = api.menus().input(joined, Component.text("Again"), "", text -> null);
            this.untilTrue(() -> this.ask(0, "menu").contains("Again"));
            this.ask(0, "close");
            same(Optional.empty(), await(closedInput));
            same(false, await(api.tasks().call(joined, () -> joined.getInventory().contains(Material.PAPER))));
        });
        this.test("menus: keep approved text until close", () -> {
            final AtomicInteger checks = new AtomicInteger();
            final var input = api.menus().input(joined, Component.text("Approve"), "right", text -> {
                checks.incrementAndGet();
                return text.equals("right") ? null : Component.text("no");
            });
            this.untilTrue(() -> this.ask(0, "menu").contains("Approve"));
            // Run both actions on the player's tick before the deferred close can execute.
            final boolean renamed = this.on(joined, () -> {
                final var handle = ((CraftPlayer) joined).getHandle();
                final var menu = (AnvilMenu) handle.containerMenu;
                final int before = checks.get();
                menu.clicked(2, 0, ContainerInput.PICKUP, handle);
                check(!input.isDone(), "expected a deferred close");
                menu.clicked(2, 0, ContainerInput.QUICK_MOVE, handle);
                same(before + 1, checks.get());
                return menu.setItemName("wrong");
            });
            same(Optional.of("right"), await(input));
            same(false, renamed);
            this.until("none", () -> this.ask(0, "menu"));
        });
        this.test("menus: approve empty text", () -> {
            final var input = api.menus().input(joined, Component.text("Empty"), "", text -> null);
            this.untilTrue(() -> this.ask(0, "menu").contains("Empty"));
            this.ask(0, "click 2 0 0");
            same(Optional.of(""), await(input));
            this.until("none", () -> this.ask(0, "menu"));
        });
        this.test("tools: plugin is disabled", () -> {
            final var second = org.bukkit.Bukkit.getPluginManager().getPlugin("ApiSecond");
            final BlastApi own = BlastApi.of(second);
            final Location place = joined.getLocation().add(0, 0, 30000);
            final ChunkAccess.Chunks chunks = await(own.chunks().load(place, 0, ChunkAccess.Priority.HIGH));
            final CompletableFuture<Void> late = own.tasks().runLater(joined, 1000, () -> { });
            final AtomicInteger runs = new AtomicInteger();
            own.tasks().repeat(joined, 1, 1, runs::incrementAndGet);
            own.menus().chest(Component.text("Closing"), 1).open(joined);
            this.untilTrue(() -> this.ask(0, "menu").contains("Closing") && runs.get() > 2);
            await(api.tasks().runGlobal(() -> org.bukkit.Bukkit.getPluginManager().disablePlugin(second)));
            check(chunks.isClosed() && late.isCancelled(), "not released");
            this.untilTrue(() -> this.ask(0, "menu").equals("none"));
            Thread.sleep(150);
            final int stopped = runs.get();
            Thread.sleep(200);
            same(stopped, runs.get());
            await(api.tasks().runGlobal(() -> org.bukkit.Bukkit.getPluginManager().enablePlugin(second)));
        });
    }
}
