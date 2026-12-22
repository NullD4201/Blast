package gatemod.mixin;

import gatemod.GateMod;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
abstract class PlayerMixin {

    @Inject(method = "tick", at = @At("HEAD"))
    private void gatemod$automatic(final CallbackInfo info) {
        final ServerPlayer self = (ServerPlayer)(Object)this;
        GateMod.probe("automatic", () -> {
            GateMod.count(-self.getId());
            if (self.tickCount % 40 == 0) {
                GateMod.touch(self);
            }
        });
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void gatemod$serialized(final CallbackInfo info) {
        GateMod.probe("serialized", () -> GateMod.count(0));
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void gatemod$parallel(final CallbackInfo info) {
        GateMod.probe("parallel", () -> {});
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void gatemod$disabled(final CallbackInfo info) {
        GateMod.probe("disabled", () -> {});
    }
}
