package poiprobe;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.portal.PortalShape;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** Destructive fixture for the private benchmark server only. */
public final class PoiProbe extends JavaPlugin implements Listener {
    private static final BlockPos BASE = new BlockPos(2801, 200, 0);
    private final ThreadLocal<ServerLevel> armed = new ThreadLocal<>();
    private int checks;

    @Override public void onEnable() {
        if (Boolean.getBoolean("blast.test.poi")) Bukkit.getPluginManager().registerEvents(this, this);
    }

    @EventHandler public void physics(BlockPhysicsEvent event) {
        ServerLevel world = armed.get();
        if (world == null) return;
        var block = event.getBlock();
        if (block.getX() == BASE.getX() && block.getY() == BASE.getY() && block.getZ() == BASE.getZ()
                && block.getWorld() == world.getWorld() && world.getBlockState(BASE).is(Blocks.NETHER_PORTAL)) {
            armed.remove();
            world.setBlock(BASE, Blocks.AIR.defaultBlockState(), 18);
        }
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!Boolean.getBoolean("blast.test.poi") || !(sender instanceof ConsoleCommandSender) || args.length != 1) return false;
        var world = (CraftWorld) Bukkit.getWorlds().getFirst();
        Bukkit.getRegionScheduler().run(this, world, BASE.getX() >> 4, BASE.getZ() >> 4, task -> {
            try {
                checks = 0;
                var level = world.getHandle();
                level.getChunkAt(BASE);
                switch (args[0]) {
                    case "cycle" -> cycle(level);
                    case "nested" -> nested(level, false);
                    case "deferred" -> nested(level, true);
                    case "frame" -> frame(level);
                    case "reload" -> {
                        verify(level);
                        checkFrame(level, true);
                    }
                    default -> throw new IllegalArgumentException();
                }
                getLogger().info("POITEST PASS " + args[0] + " checks=" + checks);
            } catch (Throwable error) {
                error.printStackTrace();
                getLogger().warning("POITEST FAIL " + args[0] + " " + error);
            } finally {
                armed.remove();
            }
        });
        return true;
    }

    private void check(ServerLevel level, BlockPos pos, net.minecraft.world.level.block.Block expected) {
        var state = level.getBlockState(pos);
        var actual = level.getPoiManager().getType(pos);
        if (!state.is(expected) || !actual.equals(PoiTypes.forState(state))) {
            throw new AssertionError(pos + " state=" + state + " poi=" + actual);
        }
        ++checks;
    }

    private void cycle(ServerLevel level) {
        for (int i = 0; i < 32; i++) {
            level.setBlock(BASE, Blocks.AIR.defaultBlockState(), 18);
            level.setBlock(BASE, Blocks.NETHER_PORTAL.defaultBlockState(), 18);
            check(level, BASE, Blocks.NETHER_PORTAL);
            level.setBlock(BASE, Blocks.BELL.defaultBlockState(), 18);
            check(level, BASE, Blocks.BELL);
            level.setBlock(BASE, Blocks.AIR.defaultBlockState(), 18);
            check(level, BASE, Blocks.AIR);
        }
        level.setBlock(BASE.east(5), Blocks.NETHER_PORTAL.defaultBlockState(), 18);
        level.setBlock(BASE.east(7), Blocks.BELL.defaultBlockState(), 18);
        verify(level);
    }

    private void verify(ServerLevel level) {
        check(level, BASE, Blocks.AIR);
        check(level, BASE.east(5), Blocks.NETHER_PORTAL);
        check(level, BASE.east(7), Blocks.BELL);
    }

    private void checkFrame(ServerLevel level, boolean lit) {
        for (int x = 0; x < 2; x++) {
            for (int y = 0; y < 3; y++) {
                check(level, BASE.offset(x, y, 6), lit ? Blocks.NETHER_PORTAL : Blocks.AIR);
            }
        }
    }

    private void frame(ServerLevel level) {
        var origin = BASE.south(6);
        for (int i = 0; i <= 8; i++) {
            for (int x = -1; x <= 2; x++) {
                for (int y = -1; y <= 3; y++) {
                    boolean border = x == -1 || x == 2 || y == -1 || y == 3;
                    level.setBlock(origin.offset(x, y, 0), (border ? Blocks.OBSIDIAN : Blocks.AIR).defaultBlockState(), 18);
                }
            }
            var shape = PortalShape.findEmptyPortalShape(level, origin, Direction.Axis.X).orElseThrow();
            if (!shape.createPortalBlocks(level, null)) throw new AssertionError("portal creation cancelled");
            checkFrame(level, true);
            if (i < 8) {
                level.setBlock(origin.west(), Blocks.AIR.defaultBlockState(), 3);
                checkFrame(level, false);
            }
        }
    }

    private void nested(ServerLevel level, boolean deferred) {
        for (int i = 0; i < 16; i++) {
            armed.set(level);
            var portal = Blocks.NETHER_PORTAL.defaultBlockState();
            if (deferred) {
                var chunk = level.getChunkAt(BASE);
                var old = chunk.setBlockState(BASE, portal, 3);
                if (old == null) throw new AssertionError("no state change");
                level.notifyAndUpdatePhysics(BASE, chunk, old, portal, portal, 3, 512);
            } else {
                level.setBlock(BASE, portal, 3);
            }
            if (armed.get() != null) throw new AssertionError("physics callback missing");
            check(level, BASE, Blocks.AIR);
        }
    }
}
