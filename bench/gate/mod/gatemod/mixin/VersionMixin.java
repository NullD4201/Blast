package gatemod.mixin;

import gatemod.GateMod;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
abstract class VersionMixin {

    @Inject(method = "tick", at = @At("TAIL"))
    private void gatemod$version(final CallbackInfo info) {
        GateMod.probe("version", () -> {});
    }
}
