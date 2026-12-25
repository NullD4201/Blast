package com.mohistmc.youer.feature.entitylimits;

import com.mohistmc.youer.feature.db.EntityLimitsDatabaseStorage;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;

/**
 * @author Mgazul
 * {@code @date} 2025/10/2 21:30
 * <p>
 * Entity spawn limits backed by database.
 */
public class EntityLimitsConfig {

    public static EntityLimitsConfig INSTANCE;
    private final EntityLimitsDatabaseStorage storage;
    // Blast - every spawned entity is checked, so the limits are not read from the database each time
    private volatile Map<String, Map<String, Integer>> limits = Map.of();

    public EntityLimitsConfig() {
        this.storage = new EntityLimitsDatabaseStorage();
    }

    public static void init() {
        INSTANCE = new EntityLimitsConfig();
        INSTANCE.storage.init();
        INSTANCE.load();
    }

    private void load() {
        Map<String, Map<String, Integer>> loaded = new HashMap<>();
        for (EntityLimits limit : storage.getAll()) {
            loaded.computeIfAbsent(limit.getWorldName(), key -> new HashMap<>()).put(limit.getEntityName(), limit.getEntityLimit());
        }
        this.limits = loaded;
    }

    public boolean hasWorld(String worldName) {
        return storage.hasWorld(worldName);
    }

    public List<EntityLimits> getEntityLimits() {
        return storage.getAll();
    }

    public void remove(String worldName, String entityName) {
        storage.remove(worldName, entityName);
        load();
    }

    public void set(String worldName, String entityName, int entityLimit) {
        storage.set(worldName, entityName, entityLimit);
        load();
    }

    /** Whether the world has as many entities of this type as the limit allows. */
    public boolean isFull(Entity entity) {
        if (limits.isEmpty()) return false;
        ServerLevel level = (ServerLevel) entity.level();
        Map<String, Integer> world = limits.get(level.getWorld().getName());
        Integer limit = world == null ? null : world.get(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString());
        if (limit == null) return false;
        int size = 0;
        for (Entity other : level.moonrise$getEntityLookup().getAllCopy()) {
            if (other.getType() == entity.getType() && !other.isRemoved() && ++size >= limit) return true;
        }
        return limit <= 0;
    }
}
