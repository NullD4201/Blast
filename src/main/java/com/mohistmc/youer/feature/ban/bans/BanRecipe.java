package com.mohistmc.youer.feature.ban.bans;

import com.mohistmc.tools.ListUtils;
import com.mohistmc.youer.YouerConfig;
import com.mohistmc.youer.feature.ban.BanConfig;
import com.mohistmc.youer.feature.ban.BanType;
import com.mohistmc.youer.feature.ban.ClickType;
import java.util.List;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.crafting.RecipeHolder;
import org.bukkit.entity.Player;

public class BanRecipe {

    public static void addBan(Player player, String key) {
        List<String> old = BanConfig.getListByType(BanType.RECIPE);
        ListUtils.isDuplicate(old, key);
        BanConfig.saveToYaml(player, ClickType.ADD, old, BanType.RECIPE);
    }

    public static List<String> getAll() {
        return MinecraftServer.getServer().getRecipeManager().getRecipes().stream().map(recipe -> recipe.id().identifier().toString()).toList();
    }

    public static boolean checkBan(RecipeHolder<?> recipe) {
        if (!YouerConfig.ban_recipe_enable) return false;
        var list = BanConfig.getListByType(BanType.RECIPE);
        return !list.isEmpty() && list.contains(recipe.id().identifier().toString());
    }
}
