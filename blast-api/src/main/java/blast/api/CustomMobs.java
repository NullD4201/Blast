package blast.api;

import java.util.Collection;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/**
 * Mobs with their own attributes, equipment, behaviour and drops, without internal classes. They are saved with the world. Their
 * behaviour and drops return after a restart as soon as the plugin registers the same id again.
 */
public interface CustomMobs {

    /**
     * Describes a mob.
     *
     * @param id its name, which is saved with each mob
     * @param type the mob that players see, such as {@code Zombie.class}
     */
    <T extends Mob> Builder<T> create(NamespacedKey id, Class<T> type);

    interface Builder<T extends Mob> {

        Builder<T> attribute(Attribute attribute, double value);

        Builder<T> name(Component name);

        /** Equipment that is not dropped. */
        Builder<T> equipment(EquipmentSlot slot, ItemStack item);

        /** Called once for every new mob, before it is added to the world. */
        Builder<T> setup(Consumer<T> action);

        /** Changes the behaviour. Called for every new mob, and whenever it is loaded again. */
        Builder<T> ai(BiConsumer<T, MobAI> action);

        /** Changes the list of dropped items when it dies. */
        Builder<T> drops(BiConsumer<T, List<ItemStack>> action);

        /**
         * Makes it available, and applies the behaviour to mobs that are loaded already.
         *
         * @throws IllegalArgumentException if the id is used already
         */
        CustomMob<T> register();
    }

    interface CustomMob<T extends Mob> extends Registration {

        NamespacedKey id();

        /**
         * Creates one. Has to be called in the region of the location.
         *
         * @throws IllegalStateException if the registration was cancelled
         */
        T spawn(Location location);

        boolean is(Entity entity);

        /** All mobs of this kind that are loaded. */
        Collection<T> loaded();
    }
}
