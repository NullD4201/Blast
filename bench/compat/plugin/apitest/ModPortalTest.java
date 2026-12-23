package apitest;

import java.lang.reflect.Method;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** 네더 포털과 이동 기능을 바꾸는 실제 모드를 설치한 서버에서, 봇과 돼지가 포털로 이동한 결과를 확인한다. */
public final class ModPortalTest extends JavaPlugin {

    @Override
    public boolean onCommand(final CommandSender sender, final Command command, final String label, final String[] args) {
        if (command.getName().equals("apitest")) {
            Thread.ofPlatform().daemon().name("apitest").start(() -> {
                try {
                    new Portals(this).run();
                } catch (final Throwable thr) {
                    Checks.failed++;
                    thr.printStackTrace();
                }
                this.getLogger().info("APITEST DONE passed " + Checks.passed + ", failed " + Checks.failed);
            });
        }
        return true;
    }

    private static final class Portals extends Checks {

        private static final int GROUND = -60;
        private final World overworld = Bukkit.getWorlds().get(0);

        Portals(final JavaPlugin plugin) {
            super(plugin);
        }

        private static ServerLevel level(final World world) {
            return ((CraftWorld) world).getHandle();
        }

        private static World world(final String key) {
            return Bukkit.getWorlds().stream().filter(world -> world.getKey().toString().equals(key)).findFirst().orElseThrow();
        }

        /** 안쪽이 2×3 인 틀을 세우고 불을 붙인다. */
        private Location portal(final World world, final int x, final int y, final int z, final BlockState frame, final BlockState corner) throws Exception {
            final Location inside = new Location(world, x + 1, y, z + 0.5);
            this.keepLoaded(inside);
            this.at(inside, () -> {
                final ServerLevel level = level(world);
                for (int dx = -1; dx <= 2; dx++) {
                    for (int dy = -1; dy <= 3; dy++) {
                        final boolean side = dx == -1 || dx == 2, end = dy == -1 || dy == 3;
                        level.setBlock(new BlockPos(x + dx, y + dy, z), side && end ? corner : side || end ? frame : Blocks.AIR.defaultBlockState(), 3);
                    }
                }
                level.setBlock(new BlockPos(x, y, z), Blocks.FIRE.defaultBlockState(), 3);
                same(Blocks.NETHER_PORTAL, level.getBlockState(new BlockPos(x, y, z)).getBlock());
                return null;
            });
            return inside;
        }

        private Location portal(final int x, final int z) throws Exception {
            return this.portal(this.overworld, x, GROUND, z, Blocks.OBSIDIAN.defaultBlockState(), Blocks.OBSIDIAN.defaultBlockState());
        }

        /** 근처에 플레이어가 없어도 엔티티가 움직이게 한다. */
        private void keepLoaded(final Location location) throws Exception {
            for (int x = -2; x <= 2; x++) {
                for (int z = -2; z <= 2; z++) {
                    final int chunkX = (location.getBlockX() >> 4) + x, chunkZ = (location.getBlockZ() >> 4) + z;
                    location.getWorld().getChunkAtAsync(chunkX, chunkZ).get().addPluginChunkTicket(this.plugin);
                }
            }
        }

        private Pig pig(final Location location) throws Exception {
            this.keepLoaded(location);
            return this.at(location, () -> location.getWorld().spawn(location, Pig.class, pig -> pig.setAI(false)));
        }

        /** 포털에 들어가서 이동할 때까지 기다린다. */
        private Location through(final Entity entity, final Location portal, final String target) throws Exception {
            this.teleport(entity, portal.clone().add(0, 0, 40)); // 포털 안에서는 대기 시간이 줄지 않는다
            Thread.sleep(100);
            this.on(entity, () -> {
                ((CraftEntity) entity).getHandle().portalCooldown = 0;
                return null;
            });
            this.teleport(entity, portal);
            return this.arrives(entity, target);
        }

        private Location arrives(final Entity entity, final String target) throws Exception {
            final long start = System.nanoTime();
            final long end = start + 20_000_000_000L;
            while (!entity.getWorld().getKey().toString().equals(target) && System.nanoTime() < end) {
                Thread.sleep(20);
            }
            same(target, entity.getWorld().getKey().toString());
            this.plugin.getLogger().info("APITEST      " + entity.getName() + " -> " + target + " " + (System.nanoTime() - start) / 1_000_000 + "ms");
            Thread.sleep(300);
            this.keepLoaded(entity.getLocation());
            return this.on(entity, entity::getLocation);
        }

        /** 포털에서 나와야 다시 이용할 수 있다. */
        private void leave(final Entity entity) throws Exception {
            this.teleport(entity, this.on(entity, entity::getLocation).add(0, 0, 40));
            Thread.sleep(200);
        }

        private BlockPos portalAt(final Location location) throws Exception {
            return this.at(location, () -> {
                final ServerLevel level = level(location.getWorld());
                final BlockPos center = BlockPos.containing(location.getX(), location.getY(), location.getZ());
                BlockPos closest = null;
                for (final BlockPos pos : BlockPos.betweenClosed(center.offset(-3, -3, -3), center.offset(3, 3, 3))) {
                    if (level.getBlockState(pos).getBlock() instanceof net.minecraft.world.level.block.NetherPortalBlock && (closest == null || pos.distSqr(center) < closest.distSqr(center))) {
                        closest = pos.immutable();
                    }
                }
                return closest;
            });
        }

        private net.minecraft.world.level.block.Block frameBelow(final World world, final BlockPos portal) throws Exception {
            return this.at(new Location(world, portal.getX(), portal.getY(), portal.getZ()), () -> {
                BlockPos pos = portal;
                while (level(world).getBlockState(pos).getBlock() instanceof net.minecraft.world.level.block.NetherPortalBlock) {
                    pos = pos.below();
                }
                return level(world).getBlockState(pos).getBlock();
            });
        }

        @Override
        void run() throws Exception {
            final Player player = bot(0);
            if (player != null) {
                this.on(player, () -> {
                    player.setGameMode(GameMode.CREATIVE);
                    player.setAllowFlight(true);
                    player.setFlying(true);
                    return null;
                });
            }
            this.test("vanilla portal, pig", () -> this.vanilla(this.pig(new Location(this.overworld, 1000, GROUND, 1040)), 1000));
            if (player != null) {
                this.test("vanilla portal, player", () -> this.vanilla(player, 3000));
            }
            if (player != null) {
                this.test("end portal, player", () -> this.end(player));
            }
            final ModList mods = ModList.get();
            if (mods.isLoaded("netherportalfix")) {
                this.test("NetherPortalFix returns to the portal that was used", () -> this.returnsTo(player, 5000));
            }
            if (mods.isLoaded("worldportal")) {
                this.test("WorldPortal, pig", () -> this.custom(this.pig(new Location(this.overworld, 7000, GROUND, 40)), 7000, Blocks.OBSIDIAN, Blocks.OBSIDIAN));
                this.test("WorldPortal, player", () -> this.custom(player, 9000, Blocks.OBSIDIAN, Blocks.OBSIDIAN));
            }
            if (mods.isLoaded("server_sided_portals")) {
                this.test("Server-Sided Portals, pig", () -> this.custom(this.pig(new Location(this.overworld, 7000, GROUND, 40)), 7000, Blocks.GOLD_BLOCK, Blocks.GOLD_BLOCK));
                this.test("Server-Sided Portals, player", () -> this.custom(player, 9000, Blocks.GOLD_BLOCK, Blocks.GOLD_BLOCK));
            }
            if (mods.isLoaded("colored_nether_portals")) {
                this.test("Colored Nether Portals keeps the color", () -> this.colored(player));
            }
            if (mods.isLoaded("heaven") && player != null) {
                this.test("Heaven Dimension, player", () -> this.heaven(player));
            }
            if (mods.isLoaded("wormhole")) {
                this.test("Wormhole, same dimension", () -> this.wormhole(11000, this.overworld));
                this.test("Wormhole, other dimension", () -> this.wormhole(12000, world("minecraft:the_nether")));
            }
        }

        private void vanilla(final Entity entity, final int x) throws Exception {
            final Location portal = this.portal(x, 1000);
            final Location arrived = this.through(entity, portal, "minecraft:the_nether");
            check(Math.abs(arrived.getX() - x / 8.0) < 20 && Math.abs(arrived.getZ() - 125) < 20, arrived);
            final BlockPos exit = this.portalAt(arrived);
            check(exit != null, "no portal at " + arrived);
            this.leave(entity);
            final Location back = this.through(entity, new Location(arrived.getWorld(), exit.getX() + 0.5, exit.getY(), exit.getZ() + 0.5), "minecraft:overworld");
            check(back.distance(portal) < 4, back + " is not at " + portal);
        }

        private void end(final Player player) throws Exception {
            final Location portal = new Location(this.overworld, 4000.5, GROUND + 5, 0.5);
            this.keepLoaded(portal);
            this.at(portal, () -> level(this.overworld).setBlock(new BlockPos(4000, GROUND + 5, 0), Blocks.END_PORTAL.defaultBlockState(), 3));
            final Location arrived = this.through(player, portal, "minecraft:the_end");
            check(arrived.distance(new Location(arrived.getWorld(), 100, 49, 0)) < 5, arrived);
            final Location back = arrived.clone().add(0, 10, 0);
            this.at(back, () -> level(back.getWorld()).setBlock(BlockPos.containing(back.getX(), back.getY(), back.getZ()), Blocks.END_PORTAL.defaultBlockState(), 3));
            this.through(player, back, "minecraft:overworld");
        }

        /** 네더에서 같은 포털로 연결되는 두 포털 가운데 가까운 쪽이 아니라 이용한 쪽으로 돌아가야 한다. */
        private void returnsTo(final Player player, final int x) throws Exception {
            final Location near = this.portal(x, 0);
            final Location first = this.through(player, near, "minecraft:the_nether");
            final BlockPos nether = this.portalAt(first);
            final Location middle = new Location(first.getWorld(), nether.getX() + 0.5, nether.getY(), nether.getZ() + 0.5);
            // 네더 포털에 대응하는 위치에서 반대쪽으로 32칸 더 먼 곳
            final int center = nether.getX() * 8, distance = Math.abs(center - near.getBlockX()) + 32;
            final Location used = this.portal(center > near.getBlockX() ? center + distance : center - distance, 0);
            this.leave(player);
            check(this.through(player, middle, "minecraft:overworld").distance(near) < 4, "first return");
            this.leave(player);
            check(this.through(player, used, "minecraft:the_nether").distance(middle) < 6, "used another portal in the nether");
            this.leave(player);
            final Location back = this.through(player, middle, "minecraft:overworld");
            check(back.distance(used) < 4, back + " is not at " + used);
        }

        /** 사용자 지정 차원으로 갔다가 돌아온다. */
        private void custom(final Entity entity, final int x, final net.minecraft.world.level.block.Block frame, final net.minecraft.world.level.block.Block created) throws Exception {
            final Location portal = this.portal(this.overworld, x, GROUND, 0, frame.defaultBlockState(), Blocks.GOLD_BLOCK.defaultBlockState());
            final Location arrived = this.through(entity, portal, "blasttest:moon");
            check(Math.abs(arrived.getX() - x) < 140 && Math.abs(arrived.getZ()) < 140, arrived);
            final BlockPos exit = this.portalAt(arrived);
            check(exit != null, "no portal at " + arrived);
            same(created, this.frameBelow(arrived.getWorld(), exit));
            this.leave(entity);
            final Location back = this.through(entity, new Location(arrived.getWorld(), exit.getX() + 0.5, exit.getY(), exit.getZ() + 0.5), "minecraft:overworld");
            check(back.distance(portal) < 4, back + " is not at " + portal);
        }

        private void colored(final Player player) throws Exception {
            final Location portal = this.portal(13000, 0);
            final ClassLoader loader = ModList.get().getModContainerById("colored_nether_portals").orElseThrow().getClass().getClassLoader();
            final Class<?> manager = Class.forName("hashduck.colored_nether_portals.util.PortalColorManager", true, Thread.currentThread().getContextClassLoader() == null ? loader : Thread.currentThread().getContextClassLoader());
            final Class<?> saved = Class.forName("hashduck.colored_nether_portals.util.PortalColorSavedData", true, manager.getClassLoader());
            final BlockPos pos = BlockPos.containing(portal.getX(), portal.getY(), portal.getZ());
            this.teleport(player, portal.clone().add(0, 0, 3));
            this.on(player, () -> {
                final var stack = new net.minecraft.world.item.ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.parse("minecraft:red_dye")));
                final ServerLevel level = level(this.overworld);
                final Method dye = List.of(manager.getMethods()).stream().filter(method -> method.getName().equals("tryDyePortal")).findFirst().orElseThrow();
                same(true, dye.invoke(null, level, pos, level.getBlockState(pos), ((CraftEntity) player).getHandle(), stack));
                check(level.getBlockState(pos).getBlock() != Blocks.NETHER_PORTAL, "not colored");
                return null;
            });
            final Location arrived = this.through(player, portal, "minecraft:the_nether");
            final BlockPos exit = this.portalAt(arrived);
            check(exit != null, "no portal at " + arrived);
            same(DyeColor.RED, this.at(arrived, () -> saved.getMethod("getColor", BlockPos.class).invoke(saved.getMethod("get", ServerLevel.class).invoke(null, level(arrived.getWorld())), exit)));
        }

        /** 높이를 확인해 명령어로 이동시키는 데이터 팩 */
        private void heaven(final Player player) throws Exception {
            this.teleport(player, new Location(this.overworld, 15000, 400, 0));
            final Location sky = this.arrives(player, "heaven:sky");
            check(Math.abs(sky.getX() - 15000) < 3, sky);
            this.teleport(player, new Location(sky.getWorld(), 15000, -40, 0));
            check(Math.abs(this.arrives(player, "minecraft:overworld").getX() - 15000) < 3, "wrong position");
        }

        private void wormhole(final int x, final World target) throws Exception {
            final Location from = new Location(this.overworld, x, GROUND, 0);
            final Pig pig = this.pig(from);
            final Class<?> helper = Class.forName("com.supermartijn642.wormhole.TeleportHelper", true, Thread.currentThread().getContextClassLoader());
            final Class<?> type = Class.forName("com.supermartijn642.wormhole.portal.PortalTarget", true, helper.getClassLoader());
            final Object to = type.getConstructor(net.minecraft.resources.ResourceKey.class, int.class, int.class, int.class, float.class, String.class, DyeColor.class)
                .newInstance(level(target).dimension(), x + 600, 100, 700, 90F, "test", DyeColor.RED);
            final Method teleport = helper.getMethod("queTeleport", net.minecraft.world.entity.Entity.class, type);
            same(true, this.on(pig, () -> teleport.invoke(null, ((CraftEntity) pig).getHandle(), to)));
            this.untilTrue(() -> pig.getWorld().equals(target) && Math.abs(pig.getLocation().getX() - x - 600) < 3 && Math.abs(pig.getLocation().getZ() - 700) < 3);
        }
    }
}
