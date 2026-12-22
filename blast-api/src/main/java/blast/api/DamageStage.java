package blast.api;

/** The stages of the damage calculation, in the order in which they are applied. */
public enum DamageStage {
    /** The damage before anything is reduced. */
    BASE,
    /** Damage that the entity took shortly before. Only applied if the entity was hurt less than half a second ago. */
    INVULNERABILITY,
    ARMOR,
    /** The resistance effect. */
    EFFECTS,
    /** Enchantments such as protection. */
    ENCHANTMENTS,
    /** Hearts of the absorption effect. */
    ABSORPTION,
    /** The damage that is subtracted from the health. */
    FINAL
}
