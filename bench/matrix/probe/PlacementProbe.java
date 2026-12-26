package probe;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class PlacementProbe extends JavaPlugin implements Listener {
    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void place(BlockPlaceEvent event) {
        var block = event.getBlockPlaced();
        if (block.getX() == 639 && block.getY() == 201 && block.getZ() == 641) {
            getLogger().info("PROBE placed=" + block.getType() + " replaced=" + event.getBlockReplacedState().getType());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void destroy(BlockBreakEvent event) {
        var block = event.getBlock();
        if (block.getX() == 639 && block.getY() == 201 && block.getZ() == 641) {
            getLogger().info("PROBE broken=" + block.getType());
        }
    }
}
