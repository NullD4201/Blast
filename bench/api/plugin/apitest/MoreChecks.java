package apitest;

import blast.api.BlastApi;
import blast.api.BlockBatch;
import blast.api.CustomMobs;
import blast.api.Hologram;
import blast.api.PlayerView;
import blast.api.Registration;
import com.destroystokyo.paper.entity.ai.Goal;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Chest;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Zombie;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** PlayerView 의 겉모습과 홀로그램, EventFlow, BlockBatch, CustomMobs */
final class MoreChecks extends Checks {

    MoreChecks(final JavaPlugin plugin) {
        super(plugin);
    }

    private static <T> T await(final CompletableFuture<T> future) throws Exception {
        return future.get(20, TimeUnit.SECONDS);
    }

    private static String hex(final String text) {
        final StringBuilder ret = new StringBuilder();
        for (final byte b : text.getBytes()) {
            ret.append(String.format("%02x", b));
        }
        return ret.toString();
    }

    /** 마지막으로 받은 데이터 */
    private String data(final int bot, final Entity entity) throws Exception {
        final String all = this.ask(bot, "raw " + entity.getEntityId() + " data");
        return all.substring(all.lastIndexOf('|') + 1);
    }

    @Override
    void run() throws Exception {
        final BlastApi api = BlastApi.of(this.plugin);
        final Location home = bot(0).getLocation();
        this.looks(api, home);
        this.events(api, home);
        this.blocks(api, home);
        this.mobs(api, home);
    }

    private Zombie zombie(final Location at) throws Exception {
        return this.at(at, () -> at.getWorld().spawn(at, Zombie.class, mob -> {
            mob.setAI(false);
            mob.setAdult();
            mob.getEquipment().clear(); // 드물게 장비를 가지고 나온다
            mob.setRemoveWhenFarAway(false);
        }));
    }

    private void looks(final BlastApi api, final Location home) throws Exception {
        final PlayerView view = api.view(bot(0));
        final Zombie zombie = this.zombie(home.clone().add(3, 0, 3));
        final String entity = "entity " + zombie.getEntityId(), equipment = "raw " + zombie.getEntityId() + " equipment";
        this.test("view: outline, name and equipment", () -> {
            this.sees(0, entity, "true");
            this.sees(1, entity, "true");
            view.glow(zombie, true);
            view.name(zombie, Component.text("OnlyForYou"));
            view.equipment(zombie, EquipmentSlot.HEAD, new ItemStack(Material.DIAMOND_HELMET));
            this.untilTrue(() -> this.data(0, zombie).contains(hex("OnlyForYou")) && this.data(0, zombie).contains("000040"));
            this.untilTrue(() -> !this.ask(0, equipment).equals("none"));
            final String fake = this.ask(0, equipment);
            check(!this.ask(1, "raw " + zombie.getEntityId() + " data").contains(hex("OnlyForYou")), "another player sees it");
            same("none", this.ask(1, equipment));
            this.on(zombie, () -> {
                zombie.customName(Component.text("RealName"));
                zombie.setFireTicks(200);
                return null;
            });
            this.untilTrue(() -> this.ask(1, "raw " + zombie.getEntityId() + " data").contains(hex("RealName")));
            Thread.sleep(200);
            check(!this.ask(0, "raw " + zombie.getEntityId() + " data").contains(hex("RealName")), "the real name is visible");
            // 다시 보이기 시작할 때도 유지된다
            view.hide(zombie);
            this.sees(0, entity, "false");
            view.show(zombie);
            this.sees(0, entity, "true");
            this.untilTrue(() -> this.data(0, zombie).contains(hex("OnlyForYou")) && !this.ask(0, equipment).equals("none"));
            check(fake.length() >= this.ask(0, equipment).length(), "equipment");
            view.resetEntity(zombie);
            this.untilTrue(() -> this.data(0, zombie).contains(hex("RealName")) && !this.data(0, zombie).contains(hex("OnlyForYou")));
            this.on(zombie, () -> {
                zombie.remove();
                return null;
            });
        });
        this.test("view: hologram", () -> {
            final Hologram hologram = view.hologram(home.clone().add(0, 3, 0), Component.text("Floating1"));
            this.untilTrue(() -> !this.ask(0, "find " + hex("Floating1")).equals("none"));
            same("none", this.ask(1, "find " + hex("Floating1")));
            hologram.text(Component.text("Floating2"));
            this.untilTrue(() -> !this.ask(0, "find " + hex("Floating2")).equals("none"));
            final var old = bot(0);
            this.ask(0, "reconnect");
            this.untilTrue(() -> bot(0) != null && bot(0) != old && bot(0).isConnected());
            this.untilTrue(() -> !this.ask(0, "find " + hex("Floating2")).equals("none"));
            hologram.move(home.clone().add(2, 3, 0));
            this.untilTrue(() -> !this.ask(0, "find " + hex("Floating2")).equals("none"));
            hologram.remove();
            this.untilTrue(() -> this.ask(0, "find " + hex("Floating2")).equals("none"));
        });
    }

    private void events(final BlastApi api, final Location home) throws Exception {
        final Zombie zombie = this.zombie(home.clone().add(-3, 0, 3)), other = this.zombie(home.clone().add(-3, 0, -3));
        this.test("events: conditions and limit", () -> {
            final AtomicInteger count = new AtomicInteger(), caused = new AtomicInteger(), removed = new AtomicInteger();
            api.on(EntityDamageEvent.class).where(event -> event.getEntity().equals(zombie)).limit(2).run(event -> count.incrementAndGet());
            final Registration cause = api.on(EntityDamageEvent.class).where(event -> event.getEntity().equals(zombie))
                .cause(chain -> chain.toString().contains("ApiTest")).run(event -> caused.incrementAndGet());
            api.on(EntityDamageEvent.class).run(event -> removed.incrementAndGet()).cancel();
            for (int i = 0; i < 4; i++) {
                this.on(zombie, () -> {
                    zombie.setNoDamageTicks(0);
                    zombie.damage(1);
                    return null;
                });
                this.on(other, () -> {
                    other.damage(1);
                    return null;
                });
            }
            same(2, count.get());
            same(0, removed.get());
            cause.cancel();
        });
        this.test("events: wait for the next one", () -> {
            final CompletableFuture<EntityDamageEvent> next = api.on(EntityDamageEvent.class).where(event -> event.getEntity().equals(zombie)).next();
            final CompletableFuture<Void> changed = next.thenAccept(event -> event.setDamage(0));
            final double health = this.on(zombie, zombie::getHealth);
            this.on(zombie, () -> {
                zombie.setNoDamageTicks(0);
                zombie.damage(5);
                return null;
            });
            await(changed);
            near(health, this.on(zombie, zombie::getHealth));
            try {
                await(api.on(EntityDamageEvent.class).where(event -> false).expire(Duration.ofMillis(300)).next());
                check(false, "no exception");
            } catch (final ExecutionException expected) {
                check(expected.getCause() instanceof TimeoutException, expected.getCause());
            }
        });
        for (final Zombie each : List.of(zombie, other)) {
            this.on(each, () -> {
                each.remove();
                return null;
            });
        }
    }

    private void blocks(final BlastApi api, final Location home) throws Exception {
        final World world = home.getWorld();
        final Location far = home.clone().add(-20000, 0, 0).toBlockLocation();
        final int x = far.getBlockX(), y = 100, z = far.getBlockZ();
        final Location chest = new Location(world, x + 5, y, z + 5), last = new Location(world, x + 99, y + 9, z + 99);
        this.test("blocks: large area with undo", () -> {
            this.at(chest, () -> {
                chest.getBlock().setType(Material.CHEST);
                ((Chest) chest.getBlock().getState()).getBlockInventory().setItem(3, new ItemStack(Material.DIAMOND, 7));
                return null;
            });
            final BlockBatch.Run run = api.blocks(world).fill(x, y, z, x + 99, y + 9, z + 99, Material.STONE.createBlockData())
                .set(x, y, z, Material.GOLD_BLOCK.createBlockData()).limit(Duration.ofMillis(3)).undoable().start();
            same(100_001L, run.total());
            final BlockBatch.Result result = await(run.result());
            // 같은 칸을 두 번 바꾸면 두 번으로 센다
            check(!result.cancelled() && result.changed() == 100_001L && run.progress() == 1.0, result);
            same(Material.GOLD_BLOCK, this.at(far, () -> world.getBlockAt(x, y, z).getType()));
            same(Material.STONE, this.at(chest, () -> chest.getBlock().getType()));
            same(Material.STONE, this.at(last, () -> last.getBlock().getType()));
            await(run.undo().result());
            same(Material.AIR, this.at(far, () -> world.getBlockAt(x, y, z).getType()));
            same(Material.AIR, this.at(last, () -> last.getBlock().getType()));
            same(new ItemStack(Material.DIAMOND, 7), this.at(chest, () -> ((Chest) chest.getBlock().getState()).getBlockInventory().getItem(3)));
            same(0, this.at(chest, () -> chest.getNearbyEntities(5, 5, 5).size()));
            try {
                run.undo();
                check(false, "undone twice");
            } catch (final IllegalStateException expected) {
                // 한 번만 되돌릴 수 있다
            }
        });
        this.test("blocks: cancel", () -> {
            final BlockBatch.Run run = api.blocks(world).fill(x, y, z, x + 199, y + 49, z + 199, Material.STONE.createBlockData())
                .limit(Duration.ofMillis(1)).undoable().start();
            this.untilTrue(() -> run.done() > 1000);
            run.cancel();
            final BlockBatch.Result result = await(run.result());
            check(result.cancelled() && run.progress() < 1.0, result);
            final BlockBatch.Result undone = await(run.undo().result());
            same(result.changed(), undone.changed());
        });
    }

    private void mobs(final BlastApi api, final Location home) throws Exception {
        final Location far = home.clone().add(-30000, 0, 0);
        final NamespacedKey id = new NamespacedKey("apitest", "guard");
        final AtomicInteger applied = new AtomicInteger();
        final java.util.function.Supplier<CustomMobs.CustomMob<Zombie>> register = () -> api.mobs().create(id, Zombie.class)
            .attribute(Attribute.MAX_HEALTH, 60).name(Component.text("Guard")).equipment(EquipmentSlot.HEAD, new ItemStack(Material.IRON_HELMET))
            .setup(Zombie::setAdult)
            .ai((mob, ai) -> {
                applied.incrementAndGet();
                ai.removeGoals(goal -> true);
                ai.<Zombie>addGoal(1, new Idle(this.plugin));
            })
            .drops((mob, drops) -> {
                drops.clear();
                drops.add(new ItemStack(Material.EMERALD, 3));
            }).register();
        this.test("mobs: spawn, unload and restore", () -> {
            final CustomMobs.CustomMob<Zombie> kind = register.get();
            try {
                register.get();
                check(false, "registered twice");
            } catch (final IllegalArgumentException expected) {
                // 같은 이름은 한 번만 등록할 수 있다
            }
            final int x = far.getBlockX() >> 4, z = far.getBlockZ() >> 4;
            this.at(far, () -> far.getWorld().addPluginChunkTicket(x, z, this.plugin));
            this.untilTrue(() -> this.at(far, () -> far.isChunkLoaded()));
            final Location ground = this.at(far, () -> far.getWorld().getHighestBlockAt(far).getLocation().add(0.5, 1, 0.5));
            final Zombie guard = this.at(far, () -> kind.spawn(ground));
            this.on(guard, () -> {
                near(60, guard.getHealth());
                same(1, api.ai(guard).goals().size());
                check(kind.is(guard) && guard.getEquipment().getHelmet().getType() == Material.IRON_HELMET, "spawned mob");
                return null;
            });
            same(1, applied.get());
            this.at(far, () -> far.getWorld().removePluginChunkTicket(x, z, this.plugin));
            this.until(0, () -> kind.loaded().size());
            this.untilTrue(() -> ((org.bukkit.craftbukkit.entity.CraftEntity) guard).getHandleRaw().isRemoved()); // 숨기기만 하고 아직 남아 있을 수 있다
            this.at(far, () -> far.getWorld().addPluginChunkTicket(x, z, this.plugin));
            this.until(1, () -> kind.loaded().size());
            this.until(2, applied::get);
            final Zombie loaded = kind.loaded().iterator().next();
            check(loaded != guard, "the mob was not unloaded");
            same(1, this.on(loaded, () -> api.ai(loaded).goals().size()));
            kind.cancel();
            // 다시 등록하면 이미 로드된 몹에도 적용한다
            final CustomMobs.CustomMob<Zombie> again = register.get();
            this.until(3, applied::get);
            this.on(loaded, () -> {
                loaded.setHealth(0);
                return null;
            });
            this.untilTrue(() -> this.at(far, () -> ground.getNearbyEntitiesByType(org.bukkit.entity.Item.class, 5).stream()
                .anyMatch(item -> item.getItemStack().equals(new ItemStack(Material.EMERALD, 3)))));
            again.cancel();
            this.at(far, () -> far.getWorld().removePluginChunkTicket(x, z, this.plugin));
        });
    }

    private record Idle(JavaPlugin plugin) implements Goal<Zombie> {

        @Override
        public boolean shouldActivate() {
            return false;
        }

        @Override
        public com.destroystokyo.paper.entity.ai.GoalKey<Zombie> getKey() {
            return com.destroystokyo.paper.entity.ai.GoalKey.of(Zombie.class, new NamespacedKey(this.plugin, "idle"));
        }

        @Override
        public java.util.EnumSet<com.destroystokyo.paper.entity.ai.GoalType> getTypes() {
            return java.util.EnumSet.of(com.destroystokyo.paper.entity.ai.GoalType.MOVE);
        }
    }
}
