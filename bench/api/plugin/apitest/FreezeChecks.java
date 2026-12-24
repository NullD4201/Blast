package apitest;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.ServerTickManager;
import org.bukkit.block.BlockFace;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Zombie;
import org.bukkit.plugin.java.JavaPlugin;

/** ServerTickManager 와 tick 명령어. 봇 근처와 멀리 떨어진 곳, 두 region 에서 확인한다. */
final class FreezeChecks extends Checks {

    private final ServerTickManager manager = Bukkit.getServerTickManager();

    FreezeChecks(final JavaPlugin plugin) {
        super(plugin);
    }

    /** 물을 놓을 곳과 몹 하나 */
    private record Site(Location water, Zombie zombie) {}

    private static <T> T await(final CompletableFuture<T> future) throws Exception {
        return future.get(15, TimeUnit.SECONDS);
    }

    private <T> T global(final java.util.concurrent.Callable<T> code) throws Exception {
        final CompletableFuture<T> result = new CompletableFuture<>();
        Bukkit.getGlobalRegionScheduler().execute(this.plugin, () -> {
            try {
                result.complete(code.call());
            } catch (final Throwable thr) {
                result.completeExceptionally(thr);
            }
        });
        return await(result);
    }

    private void freeze(final boolean frozen) throws Exception {
        this.global(() -> {
            this.manager.setFrozen(frozen);
            return null;
        });
        same(frozen, this.manager.isFrozen());
        Thread.sleep(300); // 모든 region 이 새 상태로 틱할 때까지
    }

    /** 명령어의 출력. 번역 전의 키를 비교한다. */
    private String command(final String line) throws Exception {
        final List<Component> output = new CopyOnWriteArrayList<>();
        final CommandSender sender = Bukkit.createCommandSender(output::add);
        this.global(() -> Bukkit.dispatchCommand(sender, line));
        this.untilTrue(() -> !output.isEmpty());
        Thread.sleep(100);
        return output.toString();
    }

    private void prints(final String line, final String expected) throws Exception {
        final String output = this.command(line);
        check(output.contains(expected), line + " printed " + output);
    }

    private int age(final Entity entity) throws Exception {
        return this.on(entity, entity::getTicksLived);
    }

    private Site site(final Location at) throws Exception {
        final Location water = at.toBlockLocation();
        return this.at(at, () -> {
            for (int x = -3; x <= 3; x++) {
                for (int z = -3; z <= 3; z++) {
                    water.clone().add(x, -1, z).getBlock().setType(Material.STONE);
                    water.clone().add(x, 0, z).getBlock().setType(Material.AIR);
                }
            }
            final Zombie zombie = at.getWorld().spawn(at.clone().add(6, 0, 0), Zombie.class, mob -> {
                mob.setRemoveWhenFarAway(false);
                mob.setShouldBurnInDay(false);
                mob.leaveVehicle();
                mob.setAdult();
                mob.getEquipment().clear();
            });
            return new Site(water, zombie);
        });
    }

    private Material beside(final Site site) throws Exception {
        return this.at(site.water, () -> site.water.getBlock().getRelative(BlockFace.EAST).getType());
    }

    @Override
    void run() throws Exception {
        final Location home = bot(0).getLocation().add(0, 0, 8), far = home.clone().add(24000, 0, 0);
        far.getWorld().getChunkAtAsync(far).get(15, TimeUnit.SECONDS);
        this.at(far, () -> {
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    far.getWorld().addPluginChunkTicket((far.getBlockX() >> 4) + x, (far.getBlockZ() >> 4) + z, this.plugin);
                }
            }
            return null;
        });
        final Site[] sites = {this.site(home), this.site(far)};
        try {
            this.tests(sites);
        } finally {
            this.global(() -> {
                this.manager.setFrozen(false);
                return null;
            });
            for (final Site site : sites) {
                this.at(site.water, () -> {
                    site.water.getBlock().setType(Material.AIR);
                    return null;
                });
                this.on(site.zombie, () -> {
                    site.zombie.remove();
                    return null;
                });
            }
            this.at(far, () -> {
                far.getWorld().removePluginChunkTickets(this.plugin);
                return null;
            });
        }
    }

    private void tests(final Site[] sites) throws Exception {
        this.test("freeze: water, mobs and time stop", () -> {
            for (final Site site : sites) {
                final int age = this.age(site.zombie);
                this.untilTrue(() -> this.age(site.zombie) > age); // 멈추기 전에는 동작한다
            }
            this.freeze(true);
            check(!this.manager.isRunningNormally(), "running normally");
            final int[] ages = new int[sites.length];
            for (int i = 0; i < sites.length; i++) {
                final Site site = sites[i];
                ages[i] = this.age(site.zombie);
                check(this.on(site.zombie, () -> this.manager.isFrozen(site.zombie)), "zombie is not frozen");
                this.at(site.water, () -> {
                    site.water.getBlock().setType(Material.WATER);
                    return null;
                });
            }
            final long time = this.global(() -> sites[0].water.getWorld().getGameTime());
            Thread.sleep(1500);
            for (int i = 0; i < sites.length; i++) {
                same(ages[i], this.age(sites[i].zombie));
                same(Material.AIR, this.beside(sites[i]));
            }
            same(time, this.global(() -> sites[0].water.getWorld().getGameTime()));
        });
        this.test("freeze: players keep moving", () -> {
            this.sees(0, "ticking", "20.0 true");
            check(!this.on(bot(0), () -> this.manager.isFrozen(bot(0))), "player is frozen");
            final int age = this.age(bot(0));
            this.untilTrue(() -> this.age(bot(0)) > age + 5);
            final double x = bot(0).getLocation().getX();
            this.ask(0, "walk 2");
            this.untilTrue(() -> Math.abs(bot(0).getLocation().getX() - x - 2) < 0.01);
            this.ask(0, "walk -2");
            this.untilTrue(() -> Math.abs(bot(0).getLocation().getX() - x) < 0.01);
        });
        this.test("freeze: step runs the exact number of ticks in every region", () -> {
            for (final int steps : new int[] {1, 1, 7, 20}) {
                final int[] ages = {this.age(sites[0].zombie), this.age(sites[1].zombie)};
                final long time = this.global(() -> sites[0].water.getWorld().getGameTime());
                check(this.global(() -> this.manager.stepGameIfFrozen(steps)), "did not step");
                Thread.sleep(500 + steps * 50L);
                for (int i = 0; i < sites.length; i++) {
                    same(ages[i] + steps, this.age(sites[i].zombie));
                }
                same(time + steps, this.global(() -> sites[0].water.getWorld().getGameTime()));
                same(0, this.manager.getFrozenTicksToRun());
            }
            for (final Site site : sites) {
                same(Material.WATER, this.beside(site)); // 29틱 동안 흘렀다
            }
        });
        this.test("freeze: stop stepping", () -> {
            check(this.global(() -> this.manager.stepGameIfFrozen(10000)), "did not step");
            check(this.manager.isStepping(), "not stepping");
            check(this.global(this.manager::stopStepping), "did not stop");
            Thread.sleep(300);
            final int age = this.age(sites[1].zombie);
            Thread.sleep(500);
            same(age, this.age(sites[1].zombie));
        });
        this.test("freeze: unfreeze", () -> {
            this.freeze(false);
            check(this.manager.isRunningNormally(), "not running normally");
            for (final Site site : sites) {
                final int age = this.age(site.zombie);
                this.untilTrue(() -> this.age(site.zombie) > age + 5);
            }
            this.sees(0, "ticking", "20.0 false");
            check(!this.global(() -> this.manager.stepGameIfFrozen(1)), "stepped while running");
        });
        this.test("tick command: freeze, step, query and unfreeze", () -> {
            this.prints("tick step", "commands.tick.step.fail");
            this.prints("tick freeze", "commands.tick.status.frozen");
            check(this.manager.isFrozen(), "not frozen");
            Thread.sleep(300);
            final int age = this.age(sites[1].zombie);
            this.prints("tick query", "commands.tick.query.percentiles");
            this.prints("tick step 3", "commands.tick.step.success");
            Thread.sleep(700);
            same(age + 3, this.age(sites[1].zombie));
            this.prints("tick step stop", "commands.tick.step.stop.fail");
            this.prints("tick unfreeze", "commands.tick.status.running");
            this.untilTrue(() -> this.age(sites[1].zombie) > age + 8);
        });
        this.test("tick command: rate and sprint are refused", () -> {
            this.prints("tick rate 20", "commands.tick.rate.success");
            this.prints("tick rate 40", "20 TPS");
            this.prints("tick sprint 100", "20 TPS");
            this.prints("tick sprint stop", "commands.tick.sprint.stop.fail");
            for (final Runnable call : List.<Runnable>of(() -> this.manager.setTickRate(40), () -> this.manager.requestGameToSprint(100))) {
                this.global(() -> {
                    try {
                        call.run();
                    } catch (final UnsupportedOperationException expected) {
                        return null;
                    }
                    throw new AssertionError("no exception");
                });
            }
            near(20, this.manager.getTickRate());
            check(!this.manager.isSprinting() && !this.manager.isFrozen(), "state changed");
        });
    }
}
