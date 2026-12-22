package blast.api;

import org.bukkit.World;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.plugin.Plugin;

/**
 * The entry point of the API. Everything registered through an instance belongs to its plugin or mod, and is removed
 * when the plugin is disabled.
 *
 * <p>All methods may be called from any thread unless they say otherwise. Changes that cannot be made on the calling
 * thread are made by the region that owns the player or entity, usually in its next tick.</p>
 */
public interface BlastApi {

    /** The instance of a plugin. The plugin has to be enabled. */
    static BlastApi of(final Plugin plugin) {
        return BlastProvider.get().plugin(plugin);
    }

    /** The instance of a mod. */
    static BlastApi ofMod(final String modId) {
        return BlastProvider.get().mod(modId);
    }

    /** What a player sees instead of the real world. */
    PlayerView view(Player player);

    /** The behaviour of a mob. */
    MobAI ai(Mob mob);

    /** The stages of the damage calculation. */
    DamagePipeline damage();

    /** Runs code in the region that owns a location or an entity. */
    RegionTasks tasks();

    /** The regions of the server. */
    RegionInfo regions();

    /** Loads chunks and keeps them loaded. */
    ChunkAccess chunks();

    /** The content of mods. */
    ModBridge mods();

    /** Menus made of buttons. */
    Menus menus();

    /** Listens to events with conditions. */
    <E extends Event> EventFlow<E> on(Class<E> event);

    /** Changes many blocks of a world. */
    BlockBatch blocks(World world);

    /** Mobs with their own behaviour. */
    CustomMobs mobs();
}
