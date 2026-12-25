package com.mohistmc.youer.feature;

import com.mohistmc.tools.NamedThreadFactory;
import blast.gate.CompatGate;
import blast.gate.GateOwners;
import com.mohistmc.youer.YouerConfig;
import io.papermc.paper.threadedregions.RegionizedServer;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import net.minecraft.server.MinecraftServer;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Monster;

/**
 * @author Mgazul
 * {@code @date} 2023/7/25 23:56:03
 */
public class EntityClear {

    public static final ScheduledExecutorService ENTITYCLEAR_ITEM = new ScheduledThreadPoolExecutor(1, new NamedThreadFactory("EntityClear - Item"));
    public static final ScheduledExecutorService ENTITYCLEAR_MONSTER = new ScheduledThreadPoolExecutor(1, new NamedThreadFactory("EntityClear - Monster"));

    public static void start() {
        if (YouerConfig.clear_item) {
            ENTITYCLEAR_ITEM.scheduleAtFixedRate(() -> {
                if (MinecraftServer.getServer().hasStopped()) {
                    return;
                }
                run_item();
            }, 1000 * 60, 1000L * Math.max(1, YouerConfig.clear_item_time), TimeUnit.MILLISECONDS);
        }
        if (YouerConfig.clear_monster) {
            ENTITYCLEAR_MONSTER.scheduleAtFixedRate(() -> {
                if (MinecraftServer.getServer().hasStopped()) {
                    return;
                }
                run_monster();
            }, 1000 * 60, 1000L * Math.max(1, YouerConfig.clear_monster_time), TimeUnit.MILLISECONDS);
        }
    }

    public static void stop() {
        ENTITYCLEAR_ITEM.shutdown();
        ENTITYCLEAR_MONSTER.shutdown();
    }

    // Blast start - the timers run on threads of their own, but entities belong to regions
    public static void run_item() {
        runGated(EntityClear::clearItems);
    }

    public static void run_monster() {
        runGated(EntityClear::clearMonsters);
    }

    private static void runGated(Runnable run) {
        RegionizedServer.getInstance().addTask(() -> CompatGate.run(GateOwners.BUILT_IN, run));
    }
    // Blast end

    private static void clearItems() {
        Set<String> whitelist = new java.util.HashSet<>(YouerConfig.clear_item_whitelist);
        int size_item = 0;
        for (World world : Bukkit.getWorlds()) {
            for (Entity entity : world.getEntities()) {
                if (entity instanceof Item item) {
                    if (!whitelist.contains(item.getItemStack().getType().name())) {
                        entity.remove();
                        size_item++;
                    }
                }
            }
        }
        if (!YouerConfig.clear_item_msg.isEmpty()) {
            Bukkit.broadcastMessage(YouerConfig.clear_item_msg.replace("%size%", String.valueOf(size_item)));
        }
    }

    private static void clearMonsters() {
        Set<String> whitelist = new java.util.HashSet<>(YouerConfig.clear_monster_whitelist);
        int size_monster = 0;
        for (World world : Bukkit.getWorlds()) {
            for (Entity entity : world.getEntities()) {
                if (entity instanceof Monster monster) {
                    if (!whitelist.contains(monster.getType().name()) && monster.getCustomName() == null) {
                        entity.remove();
                        size_monster++;
                    }
                }
            }
        }
        if (!YouerConfig.clear_monster_msg.isEmpty()) {
            Bukkit.broadcastMessage(YouerConfig.clear_monster_msg.replace("%size%", String.valueOf(size_monster)));
        }
    }
}
