package blast.api;

import java.util.Map;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;

/**
 * What one player sees instead of the real world. The world itself is not changed, so other players, mobs and the server
 * do not notice. The view stays until it is removed, even if the player leaves, changes the world or receives the chunk
 * again.
 *
 * <p>The client uses the visible blocks to move. A player who sees a solid block that does not exist cannot walk through
 * it, and one who sees air instead of a solid block is moved back by the server.</p>
 *
 * <p>If several plugins change the same block, the last change is visible. The others become visible when it is removed.</p>
 */
public interface PlayerView {

    /** Shows a block at a location. */
    void setBlock(Location location, BlockData block);

    /** Shows blocks at many locations with fewer packets. */
    void setBlocks(Map<Location, BlockData> blocks);

    /** Shows the real block again, or the one of another plugin. */
    void resetBlock(Location location);

    /** Resets all blocks that were set through this instance. */
    void resetBlocks();

    /** The block that was set through this instance, or null. */
    @Nullable BlockData block(Location location);

    /** Hides an entity or another player. */
    void hide(Entity entity);

    /** Stops hiding it. It stays hidden if another plugin hides it as well. */
    void show(Entity entity);

    /** Whether the entity was hidden through this instance. */
    boolean isHidden(Entity entity);

    /** Shows or removes the glowing outline of an entity, or shows its real state again if it is null. */
    void glow(Entity entity, @Nullable Boolean glowing);

    /** Shows another name above an entity, or the real one if it is null. The name of a player does not change. */
    void name(Entity entity, @Nullable Component name);

    /** Shows another item on an entity, or the real one if it is null. Use an empty item to show nothing. */
    void equipment(Entity entity, EquipmentSlot slot, @Nullable ItemStack item);

    /** Resets the outline, name and equipment of an entity that were set through this instance. */
    void resetEntity(Entity entity);

    /** Shows a text that floats in the world. */
    Hologram hologram(Location location, Component text);

    /** Removes everything that was set through this instance. */
    void reset();
}
