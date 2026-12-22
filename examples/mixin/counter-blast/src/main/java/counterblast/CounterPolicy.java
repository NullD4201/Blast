package counterblast;

import blast.mixin.api.BlastMixinPolicy;
import blast.mixin.api.MixinRules;

/** Only used by Blast, because no other server knows the file in META-INF/services. */
public final class CounterPolicy implements BlastMixinPolicy {

    @Override
    public void configure(final MixinRules rules) {
        rules.mod("counter", "[1.0,2.0)")
            .mixin("counter.mixin.ChickenMixin")
            .handler("counter$countTicks")
            .disable("All regions share a static field. Replaced by counterblast.mixin.ChickenMixin");
    }
}
