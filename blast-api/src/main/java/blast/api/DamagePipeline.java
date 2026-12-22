package blast.api;

import java.util.function.Consumer;

/**
 * Reads and changes single stages of the damage calculation of living entities. The values are the ones that NeoForge
 * uses, so mods see the changes, and changes made by mods are visible here.
 *
 * <p>Handlers run in the region of the entity, after {@code EntityDamageEvent} for all stages except
 * {@link DamageStage#BASE}, which comes before it. They are not called for hits that are cancelled or ignored earlier.
 * Every stage except {@link DamageStage#INVULNERABILITY} is called even if it does not reduce the damage.</p>
 */
public interface DamagePipeline {

    /** Handlers of the same stage run in the order in which they were registered. */
    Registration on(DamageStage stage, Consumer<DamageContext> handler);
}
