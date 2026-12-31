package probe;

import java.nio.file.Files;
import java.sql.DriverManager;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/** Synthetic data only. Never install on a live server. */
public final class RecoveryProbe extends JavaPlugin implements Listener {
    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
    }

    @EventHandler
    public void onQuit(org.bukkit.event.player.PlayerQuitEvent event) throws Exception {
        if (Boolean.getBoolean("blast.region.paceAutosave") && event.getPlayer().getName().equals("Bot00")) {
            SaveQueueCheck.verifyActive(event.getPlayer());
            getLogger().info("SAVE WINDOW OK");
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) throws Exception {
        var player = event.getPlayer();
        if (!player.getName().equals("Bot00")) return;
        String mode = System.getProperty("recovery.mode", "");
        boolean seed = mode.equals("seed");
        if (!seed && !mode.equals("verify")) return;
        if (Boolean.getBoolean("blast.region.paceAutosave")) {
            SaveQueueCheck.verify(player);
            getLogger().info("SAVE QUEUE OK");
            if (Boolean.getBoolean("blast.bench.savePressure")) SaveQueueCheck.pressure(this, player);
        }

        var db = getDataFolder().toPath().resolve("fixture.sqlite");
        if (seed) Files.createDirectories(db.getParent());
        if (Files.exists(db) == seed) throw new IllegalStateException("Unexpected DB state");
        var key = new NamespacedKey(this, "claim");
        var stack = new ItemStack(Material.GOLD_INGOT, 9);
        var owner = player.getUniqueId().toString();
        Class.forName("org.sqlite.JDBC");
        try (var conn = DriverManager.getConnection("jdbc:sqlite:" + db.toAbsolutePath());
             var stmt = conn.createStatement()) {
            if (seed) {
                stmt.execute("CREATE TABLE claims (plot TEXT PRIMARY KEY, owner TEXT, balance INTEGER, node TEXT)");
                try (var insert = conn.prepareStatement("INSERT INTO claims VALUES ('A1', ?, 12500, 'recovery.use')")) {
                    insert.setString(1, owner);
                    insert.executeUpdate();
                }
                player.getInventory().setItem(7, stack);
                player.setLevel(12);
                player.getPersistentDataContainer().set(key, PersistentDataType.STRING, "A1");
                player.saveData();
            }
            try (var row = stmt.executeQuery("SELECT owner, balance, node FROM claims WHERE plot='A1'")) {
                if (!row.next() || !owner.equals(row.getString(1)) || row.getInt(2) != 12500
                        || !"recovery.use".equals(row.getString(3)) || player.hasPermission("recovery.use"))
                    throw new IllegalStateException("Claim or permission mismatch");
                player.addAttachment(this, row.getString(3), true);
            }
        }
        if (!player.hasPermission("recovery.use") || !stack.equals(player.getInventory().getItem(7))
                || player.getLevel() != 12 || !"A1".equals(player.getPersistentDataContainer().get(key, PersistentDataType.STRING)))
            throw new IllegalStateException("Player mismatch");
        getLogger().info("RECOVERY OK " + mode);
    }
}
