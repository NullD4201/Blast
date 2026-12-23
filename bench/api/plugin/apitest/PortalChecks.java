package apitest;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** 포털에 들어간 플레이어도 반대편이 준비될 때까지 원래 월드에서 활동한다. */
final class PortalChecks extends Checks {

    private static final int FAR = 90_000;

    PortalChecks(final JavaPlugin plugin) {
        super(plugin);
    }

    /** 포털 블록 없이 포털 이동만 시작한다. */
    private static boolean nether(final Entity entity) {
        final net.minecraft.world.entity.Entity handle = ((CraftEntity) entity).getHandle();
        return handle.netherPortalLogicAsync(handle.blockPosition());
    }

    private static boolean besidePortal(final Player player) {
        final Block feet = player.getLocation().getBlock();
        for (int x = -2; x <= 2; x++) {
            for (int y = -2; y <= 2; y++) {
                for (int z = -2; z <= 2; z++) {
                    if (feet.getRelative(x, y, z).getType() == Material.NETHER_PORTAL) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @Override
    void run() throws Exception {
        final Player player = bot(1);
        final Location home = player.getLocation();
        final World overworld = home.getWorld();

        this.test("portal: active until the target is loaded", () -> {
            this.teleport(player, home.clone().add(0, 0, FAR));
            this.on(player, () -> {
                check(nether(player), "refused");
                check(player.isValid() && player.getWorld() == overworld, "the player has left the world");
                check(nether(player), "a second portal was not ignored");
                return null;
            });
            this.untilTrue(() -> {
                return this.on(player, () -> player.getWorld().getEnvironment() == World.Environment.NETHER);
            });
            check(this.on(player, () -> besidePortal(player)), "not beside a portal");
        });

        this.test("portal: a teleport replaces a waiting one", () -> {
            final Location start = home.clone().add(FAR, 0, 0), near = start.clone().add(5, 0, 0);
            this.teleport(player, start);
            check(this.on(player, () -> {
                check(nether(player), "refused");
                return player.teleportAsync(near);
            }).get(10, java.util.concurrent.TimeUnit.SECONDS), "the teleport failed");
            Thread.sleep(3000);
            check(this.on(player, () -> player.getWorld() == overworld && player.getLocation().distance(near) < 3.0), "wrong place");
        });

        this.test("portal: a cancelled movement keeps a waiting one", () -> {
            this.teleport(player, home.clone().add(-FAR, 0, FAR));
            this.withoutMovement(1, () -> {
                this.on(player, () -> {
                    check(nether(player), "refused");
                    return null;
                });
                this.ask(1, "look 45");
                Thread.sleep(60);
                this.ask(1, "look 135");
                this.untilTrue(() -> this.on(player, () -> player.getWorld().getEnvironment() == World.Environment.NETHER));
            });
        });

        this.test("portal: walking away cancels it", () -> {
            final Location start = home.clone().add(FAR, 0, FAR);
            this.teleport(player, start);
            Thread.sleep(500); // 클라이언트가 순간이동을 확인하면 서버가 그 위치로 되돌린다
            this.on(player, () -> {
                check(nether(player), "refused");
                final net.minecraft.world.entity.Entity handle = ((CraftEntity) player).getHandle();
                handle.setPos(handle.getX() + 20, handle.getY(), handle.getZ());
                return null;
            });
            Thread.sleep(3000);
            check(this.on(player, () -> player.getWorld() == overworld), "wrong world");
        });

        this.test("portal: the block, with a vehicle", () -> {
            final Location start = home.clone().add(-FAR, 0, 0);
            this.teleport(player, start);
            final Entity boat = this.on(player, () -> {
                final Entity spawned = overworld.spawnEntity(player.getLocation(), EntityType.OAK_BOAT);
                check(spawned.addPassenger(player), "not mounted");
                spawned.setGravity(false);
                for (int x = -1; x <= 1; x++) {
                    for (int y = -1; y <= 1; y++) {
                        for (int z = -1; z <= 1; z++) {
                            spawned.getLocation().getBlock().getRelative(x, y, z).setType(Material.NETHER_PORTAL, false);
                        }
                    }
                }
                return spawned;
            });
            this.untilTrue(() -> this.on(player, () -> player.getWorld().getEnvironment() == World.Environment.NETHER && player.isInsideVehicle()));
            this.on(player, () -> {
                final Entity vehicle = player.getVehicle();
                same(boat.getUniqueId(), vehicle.getUniqueId());
                player.leaveVehicle();
                vehicle.remove();
                return null;
            });
        });

        this.test("portal: the end", () -> {
            this.teleport(player, home.clone().add(5, 0, 5));
            this.on(player, () -> {
                final net.minecraft.world.entity.Entity handle = ((CraftEntity) player).getHandle();
                check(handle.endPortalLogicAsync(handle.blockPosition()), "refused");
                check(player.isValid() && player.getWorld() == overworld, "the player has left the world");
                return null;
            });
            this.untilTrue(() -> this.on(player, () -> player.getWorld().getEnvironment() == World.Environment.THE_END));
            check(this.on(player, () -> player.getLocation().subtract(0, 1, 0).getBlock().getType() == Material.OBSIDIAN), "not on the platform");
        });

        this.test("portal: death cancels a waiting one", () -> {
            this.teleport(player, home.clone().add(0, 0, -FAR));
            this.on(player, () -> {
                check(nether(player), "refused");
                player.setHealth(0.0);
                return null;
            });
            this.untilTrue(() -> this.on(player, () -> !player.isDead()));
            Thread.sleep(2000);
            check(this.on(player, () -> player.getWorld() == overworld), "wrong world");
        });
        this.teleport(player, home);
    }
}
