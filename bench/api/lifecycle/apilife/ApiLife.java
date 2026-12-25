package apilife;

import java.util.concurrent.Callable;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Chest;
import org.bukkit.entity.ArmorStand;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServerLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** 서버가 켜지고 꺼지는 동안의 동작을 확인한다. 같은 월드로 두 번 실행하면 두 번째에서 저장된 결과를 검사한다. */
public final class ApiLife extends JavaPlugin implements Listener {
    private boolean loaded;
    private ArmorStand stand;

    private void test(final String name, final Callable<Object> body, final Object expected) {
        try {
            final Object actual = body.call();
            this.getLogger().info("LIFE " + (expected.equals(actual) ? "ok   " : "FAIL ") + name + (expected.equals(actual) ? "" : ": " + actual));
        } catch (final Throwable thr) {
            this.getLogger().log(java.util.logging.Level.SEVERE, "LIFE FAIL " + name, thr);
        }
    }

    @Override
    public void onEnable() {
        this.test("enabled before the worlds", () -> Bukkit.getWorlds().size(), 0);
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTask(this, () -> this.test("task runs after ServerLoadEvent", () -> this.loaded, true));
        Bukkit.getScheduler().runTaskLater(this, () -> this.test("delayed task runs after ServerLoadEvent", () -> this.loaded, true), 1L);
    }

    private static Location near() {
        final Location spawn = Bukkit.getWorlds().getFirst().getSpawnLocation().toBlockLocation();
        spawn.setY(150);
        return spawn;
    }

    private static Location far() {
        return near().add(5000, 0, 5000);
    }

    @EventHandler
    public void onLoad(final ServerLoadEvent event) {
        this.loaded = true;
        final World world = near().getWorld();
        if (this.getDataFolder().exists()) {
            this.test("block near the spawn was saved", () -> near().getBlock().getType(), Material.DIAMOND_BLOCK);
            this.test("block in an unloaded chunk was saved", () -> far().getBlock().getType(), Material.GOLD_BLOCK);
            this.test("chest was saved", () -> ((Chest) near().add(0, 2, 0).getBlock().getState()).getInventory().getItem(3), new ItemStack(Material.EMERALD, 12));
            Bukkit.getScheduler().runTaskLater(this, () -> {
                this.test("spawned entity was saved", () -> count(near(), "spawned"), 1L);
                this.test("moved entity was saved at the target", () -> count(far(), "moved"), 1L);
                this.test("moved entity is gone from the start", () -> count(near(), "moved"), 0L);
                this.getLogger().info("LIFE DONE");
            }, 60L);
            far().getChunk().addPluginChunkTicket(this);
        } else {
            this.stand = world.spawn(near().add(0.5, 5, 0.5), ArmorStand.class, stand -> prepare(stand, "moved"));
            Bukkit.getScheduler().runTaskLater(this, () -> this.getLogger().info("LIFE DONE"), 40L);
        }
        near().getChunk().addPluginChunkTicket(this);
    }

    private static void prepare(final ArmorStand stand, final String tag) {
        stand.setGravity(false);
        stand.addScoreboardTag(tag);
    }

    private static long count(final Location at, final String tag) {
        return at.getWorld().getNearbyEntities(at, 10, 10, 10).stream().filter(entity -> entity.getScoreboardTags().contains(tag)).count();
    }

    @Override
    public void onDisable() {
        if (this.getDataFolder().exists()) {
            return;
        }
        this.test("disable: change a block", () -> {
            near().getBlock().setType(Material.DIAMOND_BLOCK);
            return near().getBlock().getType();
        }, Material.DIAMOND_BLOCK);
        this.test("disable: change a block in an unloaded chunk", () -> {
            far().getBlock().setType(Material.GOLD_BLOCK);
            return far().getBlock().getType();
        }, Material.GOLD_BLOCK);
        this.test("disable: fill a chest", () -> {
            final var block = near().add(0, 2, 0).getBlock();
            block.setType(Material.CHEST);
            ((Chest) block.getState()).getInventory().setItem(3, new ItemStack(Material.EMERALD, 12));
            return ((Chest) block.getState()).getInventory().getItem(3).getAmount();
        }, 12);
        this.test("disable: spawn an entity", () -> near().getWorld().spawn(near().add(0.5, 4, 0.5), ArmorStand.class, stand -> prepare(stand, "spawned")).isValid(), true);
        this.test("disable: teleport an entity far away", () -> this.stand.teleport(far().add(0.5, 1, 0.5)) && this.stand.getLocation().distance(far()) < 3, true);
        this.getDataFolder().mkdirs();
    }
}
