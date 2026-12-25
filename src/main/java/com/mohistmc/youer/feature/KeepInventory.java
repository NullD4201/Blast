package com.mohistmc.youer.feature;

import com.mohistmc.youer.YouerConfig;
import net.minecraft.server.level.ServerPlayer;

/**
 * Decides whether players keep their items and experience, in addition to the game rule keep_inventory.
 *
 * @author Mgazul
 * {@code @date} 2023/7/24 2:54:00
 */
public class KeepInventory {

    public static boolean inventory(ServerPlayer player) {
        return hasPermission(player, YouerConfig.keepinventory_inventory_permission) || setting(player, YouerConfig.keepinventory_inventory, "inventory");
    }

    public static boolean exp(ServerPlayer player) {
        return hasPermission(player, YouerConfig.keepinventory_exp_permission) || setting(player, YouerConfig.keepinventory_exp, "exp");
    }

    private static boolean setting(ServerPlayer player, boolean global, String name) {
        if (YouerConfig.keepinventory_global) return global;
        return YouerConfig.config.getBoolean("keepinventory." + player.level().getWorld().getName() + "." + name, false);
    }

    private static boolean hasPermission(ServerPlayer player, String permission) {
        return YouerConfig.keepinventory_permission_enable && player.getBukkitEntity().hasPermission(permission);
    }
}
