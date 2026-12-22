package blast.mixin.api;

/**
 * Collects the rules of a {@link BlastMixinPolicy}.
 *
 * <pre>{@code
 * rules.mod("othermod", "[2.1.0,2.2.0)")
 *      .mixin("com.example.othermod.mixin.UnsafeMixin")
 *      .handler("othermod$onTick")
 *      .disable("shares a static field, replaced by our own Mixin");
 * }</pre>
 *
 * <p>Rules in {@code blast-config/mixins.yml} of the server come first. If several mods have rules for the same method, the
 * strictest is used: disable, then serialize, then parallel.</p>
 */
public interface MixinRules {

    /** All versions of a mod. Prefer {@link #mod(String, String)}, because other versions may work differently. */
    Mod mod(String modId);

    /**
     * Versions of a mod.
     *
     * @param versions a range as in {@code neoforge.mods.toml}. The rules are not applied to other versions, and a warning is logged
     * @throws IllegalArgumentException if the range is invalid
     */
    Mod mod(String modId, String versions);

    interface Mod {

        /** @param className the full name of the Mixin class */
        Mixin mixin(String className);
    }

    /** The methods that a Mixin adds to Minecraft. */
    interface Mixin extends Target {

        /** Only one method of the Mixin. */
        Target handler(String methodName);
    }

    interface Target {

        /** Does not add the code to Minecraft. Interfaces, accessors and new members of the Mixin stay. */
        Mod disable(String reason);

        /** Runs the code in one region at a time, even if the mod declares that it supports regions. */
        Mod serialize(String reason);

        /** Runs the code in several regions at the same time. */
        Mod parallel(String reason);
    }
}
