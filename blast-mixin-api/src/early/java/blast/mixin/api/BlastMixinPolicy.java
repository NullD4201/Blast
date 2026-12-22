package blast.mixin.api;

/**
 * Decides how Blast treats the Mixins of other mods.
 *
 * <p>Implementations need a public constructor without parameters and are listed in
 * {@code META-INF/services/blast.mixin.api.BlastMixinPolicy}. Blast creates them before any class of Minecraft or a mod is
 * loaded, so they must not use such classes, except other classes of the same mod with the same restriction. Other servers
 * ignore them.</p>
 */
public interface BlastMixinPolicy {

    void configure(MixinRules rules);
}
