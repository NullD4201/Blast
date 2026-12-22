package blast.api;

import java.util.Optional;
import java.util.Set;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;

/** Uses the content of mods without their classes. */
public interface ModBridge {

    boolean isLoaded(String modId);

    /** The version of a mod, if it is loaded. */
    Optional<String> version(String modId);

    Set<String> mods();

    /** All items of Minecraft and the mods. */
    Set<NamespacedKey> items();

    Set<NamespacedKey> blocks();

    Set<NamespacedKey> entities();

    Set<NamespacedKey> fluids();

    /** The id of an item, such as {@code create:wrench}. */
    NamespacedKey id(ItemStack item);

    NamespacedKey id(BlockData block);

    NamespacedKey id(Entity entity);

    /** @throws IllegalArgumentException if there is no such item */
    ItemStack item(NamespacedKey id, int amount);

    /**
     * A block, optionally with properties, such as {@code create:shaft[axis=x]}.
     *
     * @throws IllegalArgumentException if there is no such block or property
     */
    BlockData block(String block);

    /**
     * Creates an entity. Has to be called in the region of the location.
     *
     * @return nothing if a plugin or mod prevented it
     * @throws IllegalArgumentException if there is no such entity, or it cannot be spawned
     */
    Optional<Entity> spawn(NamespacedKey id, Location location);

    /**
     * The items that other blocks can move in and out of a block.
     *
     * @param side the side of the block, or null for its whole content if the mod supports that
     * @return nothing if the block has none at this side
     */
    Optional<Items> items(Block block, @Nullable BlockFace side);

    /** The inventory of an entity. */
    Optional<Items> items(Entity entity);

    /** The content of an item, such as a backpack. */
    Optional<Items> items(ItemStack item);

    Optional<Fluids> fluids(Block block, @Nullable BlockFace side);

    Optional<Fluids> fluids(Entity entity, @Nullable BlockFace side);

    /** The fluid in an item. Items that become another item when they are filled, such as buckets, can only be read. */
    Optional<Fluids> fluids(ItemStack item);

    Optional<Energy> energy(Block block, @Nullable BlockFace side);

    Optional<Energy> energy(Entity entity, @Nullable BlockFace side);

    Optional<Energy> energy(ItemStack item);

    /*
     * The storages are the ones of the mod and not copies. They must only be used in the region of the block or entity, and
     * have to be requested again in later ticks, because the block may have been replaced.
     *
     * With "simulate", the methods return the same amount, but nothing is changed.
     */

    /** Items, see {@link ModBridge#items(Block, BlockFace)}. */
    interface Items {

        int slots();

        /** The item in a slot, or null if it is empty. The amount may be larger than a normal stack. */
        @Nullable ItemStack item(int slot);

        /** The largest amount of the item that fits into the slot. */
        long capacity(int slot, ItemStack item);

        /** @return the amount that was inserted */
        int insert(ItemStack item, boolean simulate);

        int insert(int slot, ItemStack item, boolean simulate);

        /** Removes items that are equal to the given one, up to its amount. @return the amount that was removed */
        int extract(ItemStack item, boolean simulate);

        int extract(int slot, int amount, boolean simulate);
    }

    /** Fluids in millibuckets. */
    interface Fluids {

        int tanks();

        /** The fluid in a tank, or null if it is empty. */
        @Nullable NamespacedKey fluid(int tank);

        long amount(int tank);

        long capacity(int tank, NamespacedKey fluid);

        int insert(NamespacedKey fluid, int amount, boolean simulate);

        int extract(NamespacedKey fluid, int amount, boolean simulate);
    }

    /** Energy in FE. */
    interface Energy {

        long amount();

        long capacity();

        int insert(int amount, boolean simulate);

        int extract(int amount, boolean simulate);
    }
}
