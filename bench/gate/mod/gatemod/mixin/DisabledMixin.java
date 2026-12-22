package gatemod.mixin;

import gatemod.GateMod;
import gatemod.PlayerAccess;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
abstract class DisabledMixin implements PlayerAccess {

    @Override
    public int gatemod$marker() {
        return 1;
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void gatemod$tail(final CallbackInfo info) {
        GateMod.probe("disabled class", () -> {});
    }
}
