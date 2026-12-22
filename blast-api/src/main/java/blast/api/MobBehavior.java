package blast.api;

import org.bukkit.entity.Mob;

/** A behaviour for a mob with a brain. All methods run in the region of the mob. */
public interface MobBehavior {

    /** Shown by {@link MobAI#behaviors()}. */
    default String name() {
        return this.getClass().getName();
    }

    boolean canStart(Mob mob);

    default boolean canContinue(final Mob mob) {
        return this.canStart(mob);
    }

    default void start(final Mob mob) {
    }

    default void tick(final Mob mob) {
    }

    default void stop(final Mob mob) {
    }
}
