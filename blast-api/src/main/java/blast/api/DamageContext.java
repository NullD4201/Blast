package blast.api;

import org.bukkit.damage.DamageSource;
import org.bukkit.entity.LivingEntity;

/** A stage of the calculation of one hit. Only valid while the handler runs. */
public interface DamageContext {

    LivingEntity entity();

    DamageSource source();

    DamageStage stage();

    /** The damage before anything was changed. */
    double original();

    /** The damage before this stage. */
    double incoming();

    /** How much this stage subtracts, 0 in {@link DamageStage#BASE} and {@link DamageStage#FINAL}. */
    double reduction();

    /** Changes how much this stage subtracts. A negative value increases the damage. */
    void setReduction(double reduction);

    /** The damage after this stage. */
    double damage();

    /** Changes the damage after this stage. Must not be negative. */
    void setDamage(double damage);

    /** The reduction of a stage that was applied already, otherwise 0. */
    double reduction(DamageStage stage);

    /**
     * Applies the hit even if the entity was hurt a moment ago, without subtracting the damage it took then.
     * Can only be called in {@link DamageStage#BASE}.
     */
    void ignoreInvulnerability();

    /** Changes for how many ticks the entity is protected after this hit, 20 by default. */
    void setInvulnerabilityTicks(int ticks);
}
