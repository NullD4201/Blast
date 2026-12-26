package probe;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;
import org.bukkit.Material;
import org.bukkit.block.Chest;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** Destructive fixture. Enable only in the isolated F world, on the synthetic admin account. */
public final class SnapshotProbe extends JavaPlugin implements Listener {
    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
    }

    private static boolean fixture(BlockPlaceEvent event) {
        var block = event.getBlockPlaced();
        return event.getPlayer().isOp() && event.getPlayer().getName().equals("Bot01")
            && block.getX() == 638 && block.getY() == 201;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void cancel(BlockPlaceEvent event) {
        if (fixture(event) && event.getBlockPlaced().getZ() == 642) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void observe(BlockPlaceEvent event) {
        if (!fixture(event)) return;
        var old = event.getBlockReplacedState();
        var block = event.getBlockPlaced();
        String data = "";
        if (old instanceof Chest chest) {
            ItemStack stack = chest.getSnapshotInventory().getItem(3);
            data = " chest=" + (stack == null ? "empty" : stack.getType() + "x" + stack.getAmount());
        }
        if (event instanceof BlockMultiPlaceEvent multi) {
            data = " multi=" + multi.getReplacedBlockStates().stream()
                .map(s -> s.getY() + ":" + s.getType()).toList();
        }
        getLogger().info("SNAP z=" + block.getZ() + " placed=" + block.getType() + " old=" + old.getType()
            + " hand=" + event.getHand() + " cancelled=" + event.isCancelled() + data);
    }

    @EventHandler
    public void simulateReplacement(PlayerCommandPreprocessEvent event) {
        if (!event.getMessage().equals("/snapshotcheck") || !event.getPlayer().isOp()
                || !event.getPlayer().getName().equals("Bot01")) return;
        event.setCancelled(true);
        var player = ((CraftPlayer) event.getPlayer()).getHandle();
        var level = player.level();
        var pos = new BlockPos(638, 201, 640);
        var block = event.getPlayer().getWorld().getBlockAt(638, 201, 640);
        block.setType(Material.CHEST, false);
        ((Chest) block.getState()).getBlockInventory().setItem(3, new ItemStack(Material.EMERALD, 7));
        var saved = BlockSnapshot.create(level.dimension(), level, pos);
        block.setType(Material.BARREL, false);
        EventHooks.onBlockPlace(player, saved, Direction.UP, InteractionHand.MAIN_HAND);
    }
}
