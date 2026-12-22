package counterblast.mixin;

import blast.mixin.api.BlastParallel;
import counterblast.RegionCounter;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.animal.chicken.Chicken;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Chicken.class)
abstract class ChickenMixin {

    @BlastParallel // every region has its own counter, and a chicken belongs to the region that ticks it
    @Inject(method = "aiStep", at = @At("TAIL"))
    private void counterblast$countTicks(final CallbackInfo info) {
        final Chicken self = (Chicken) (Object) this;
        if (self.level() instanceof final ServerLevel level && RegionCounter.next() % 100 == 0) {
            self.spawnAtLocation(level, Items.FEATHER);
        }
    }
}
