package blast.api;

import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;

/**
 * One step of an {@link EventCause}.
 *
 * @param kind     what it is
 * @param id       the name of the player, the id of the type of the entity, block or item, the name of the plugin, the id
 *                 of the mod, or the command without a slash
 * @param entity   the player or entity, or null if there is none or if it does not exist anymore
 * @param location where the block is, or null if it is not a block
 * @param item     a copy of the item, or null if it is not an item
 */
public record Cause(Kind kind, String id, @Nullable Entity entity, @Nullable Location location, @Nullable ItemStack item) {

    public enum Kind {
        PLAYER,
        /** Includes projectiles, primed TNT and falling blocks. */
        ENTITY,
        BLOCK,
        /** The item that the previous player used. */
        ITEM,
        COMMAND,
        PLUGIN,
        MOD
    }

    public @Nullable Player player() {
        return this.entity instanceof final Player player ? player : null;
    }

    @Override
    public String toString() {
        return this.kind + "(" + this.id + ")";
    }
}
