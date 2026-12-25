package com.mohistmc.youer.feature.ban.bans;

import com.mohistmc.tools.ListUtils;
import com.mohistmc.youer.YouerConfig;
import com.mohistmc.youer.feature.ban.BanConfig;
import com.mohistmc.youer.feature.ban.BanType;
import com.mohistmc.youer.feature.ban.ClickType;
import com.mohistmc.youer.util.I18n;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent;

/**
 * @author Mgazul
 * {@code @date} 2026/2/10 22:32
 */
public class BanWorld {

    public static void addBan(Player player, String key) {
        List<String> old = BanConfig.getListByType(BanType.WORLD);
        ListUtils.isDuplicate(old, key);
        BanConfig.saveToYaml(player, ClickType.ADD, old, BanType.WORLD);
    }

    public static List<String> getAll() {
        return Bukkit.getWorlds().stream().map(world -> world.getKey().toString()).toList();
    }

    public static boolean checkBan(World world) {
        return YouerConfig.ban_world_enable && BanConfig.getListByType(BanType.WORLD).contains(world.getKey().toString());
    }

    /** Players cannot enter a banned world, but they can move inside of it and leave it. */
    public static void onTeleport(PlayerTeleportEvent event) {
        World to = event.getTo().getWorld();
        if (!event.isCancelled() && !to.equals(event.getFrom().getWorld()) && checkBan(to)) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(I18n.as("bans.world.denied", to.getName()));
        }
    }
}
