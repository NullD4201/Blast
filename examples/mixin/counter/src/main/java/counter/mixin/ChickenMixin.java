package counter.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.animal.chicken.Chicken;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Chicken.class)
abstract class ChickenMixin {

    /** All chickens of the server share this, which is not possible if several regions tick at the same time. */
    @Unique
    private static int counter$ticks;

    @Inject(method = "aiStep", at = @At("TAIL"))
    private void counter$countTicks(final CallbackInfo info) {
        final Chicken self = (Chicken) (Object) this;
        if (self.level() instanceof final ServerLevel level && ++counter$ticks % 100 == 0) {
            self.spawnAtLocation(level, Items.FEATHER);
        }
    }
}
