package apitest;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** 생성되지 않은 곳으로 순간이동하는 플레이어는 목적지가 준비될 때까지 원래 자리에서 활동한다. */
final class TeleportChecks extends Checks {

    TeleportChecks(final JavaPlugin plugin) {
        super(plugin);
    }

    private static boolean result(final CompletableFuture<Boolean> teleport) throws Exception {
        return teleport.get(15, TimeUnit.SECONDS);
    }

    @Override
    void run() throws Exception {
        final Player player = bot(1);
        final Location home = player.getLocation();

        this.test("teleport: active until the target is loaded", () -> {
            final Location far = home.clone().add(20_000, 0, 0);
            final CompletableFuture<Boolean> teleport = this.on(player, () -> {
                final CompletableFuture<Boolean> started = player.teleportAsync(far);
                check(!started.isDone(), "the target was already loaded");
                check(player.isValid(), "the player has left the world");
                same(home.getBlockX(), player.getLocation().getBlockX());
                return started;
            });
            check(result(teleport), "failed");
            check(this.on(player, () -> player.getLocation().distance(far) < 3.0), "wrong place");
            check(this.at(far, () -> far.getChunk().getEntities().length > 0), "not in the chunk");
        });

        this.test("teleport: a later teleport replaces a waiting one", () -> {
            final Location first = home.clone().add(20_000, 0, 20_000), second = home.clone().add(0, 0, 20_000);
            final CompletableFuture<Boolean>[] teleports = this.on(player, () -> new CompletableFuture[] {player.teleportAsync(first), player.teleportAsync(second)});
            check(!result(teleports[0]), "the first teleport succeeded");
            check(result(teleports[1]), "the second teleport failed");
            Thread.sleep(1000);
            check(this.on(player, () -> player.getLocation().distance(second) < 3.0), "wrong place");
        });

        this.test("teleport: a teleport nearby replaces a waiting one", () -> {
            final Location near = home.clone().add(5, 0, 20_000), far = home.clone().add(40_000, 0, 0);
            final CompletableFuture<Boolean>[] teleports = this.on(player, () -> new CompletableFuture[] {player.teleportAsync(far), player.teleportAsync(near)});
            check(!result(teleports[0]), "the first teleport succeeded");
            check(result(teleports[1]), "the second teleport failed");
            Thread.sleep(1500);
            check(this.on(player, () -> player.getLocation().distance(near) < 3.0), "wrong place");
        });

        this.test("teleport: a cancelled movement keeps a waiting one", () -> {
            final Location far = home.clone().add(60_000, 0, 20_000);
            this.withoutMovement(1, () -> {
                final CompletableFuture<Boolean> teleport = this.on(player, () -> player.teleportAsync(far));
                this.ask(1, "look 90");
                check(result(teleport), "failed");
                this.ask(1, "look 180");
                Thread.sleep(200);
            });
            check(this.on(player, () -> player.getLocation().distance(far) < 3.0), "wrong place");
        });

        this.test("teleport: a passenger's vehicle", () -> {
            final Location far = home.clone().add(40_000, 0, 20_000);
            final org.bukkit.entity.Entity[] boat = new org.bukkit.entity.Entity[1];
            final CompletableFuture<Boolean> teleport = this.on(player, () -> {
                boat[0] = player.getWorld().spawnEntity(player.getLocation(), org.bukkit.entity.EntityType.OAK_BOAT);
                check(boat[0].addPassenger(player), "not mounted");
                final CompletableFuture<Boolean> started = boat[0].teleportAsync(far);
                check(player.isValid(), "the player has left the world");
                return started;
            });
            check(result(teleport), "failed");
            this.untilTrue(() -> this.on(player, () -> player.getLocation().distance(far) < 3.0 && player.isInsideVehicle()));
            this.on(player, () -> {
                final org.bukkit.entity.Entity vehicle = player.getVehicle();
                player.leaveVehicle();
                vehicle.remove();
                return null;
            });
        });

        this.test("teleport: death cancels a waiting one", () -> {
            final Location far = home.clone().add(60_000, 0, 0);
            final CompletableFuture<Boolean> teleport = this.on(player, () -> {
                final CompletableFuture<Boolean> started = player.teleportAsync(far);
                player.setHealth(0.0);
                return started;
            });
            check(!result(teleport), "the teleport succeeded");
            this.untilTrue(() -> this.on(player, () -> !player.isDead()));
            Thread.sleep(1000);
            check(this.on(player, () -> player.getLocation().distance(far) > 1000.0), "wrong place");
        });
        this.test("teleport: a method of the server moves a mob to another region", () -> {
            final Location far = home.clone().add(80_000, 0, 0);
            final org.bukkit.entity.Entity pig = this.at(home, () -> home.getWorld().spawn(home, org.bukkit.entity.Pig.class));
            this.on(pig, () -> {
                blast.gate.CompatGate.run(blast.gate.ServerTasks.UNKNOWN, () ->
                    ((org.bukkit.craftbukkit.entity.CraftEntity) pig).getHandle().teleportTo(far.getX(), far.getY(), far.getZ()));
                return null;
            });
            this.at(far, () -> {
                check(pig.isValid() && pig.getLocation().distance(far) < 3.0, pig.getLocation());
                check(far.getChunk().getEntities().length > 0, "not in the chunk");
                pig.remove();
                return null;
            });
        });
        this.teleport(player, home);
    }
}
