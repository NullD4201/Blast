package gatemod.mixin;

import gatemod.GateMod;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.CustomSpawner;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.ServerLevelData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 인자가 바닐라와 달라진 메서드. 모드처럼 바닐라의 형태로 작성한다. */
@Mixin(ServerLevel.class)
abstract class MovedMixin {

    @Inject(method = "<init>", at = @At("TAIL"))
    private void gatemod$created(final MinecraftServer server, final Executor executor, final LevelStorageSource.LevelStorageAccess storage, final ServerLevelData data,
                                 final ResourceKey<Level> dimension, final LevelStem stem, final boolean debug, final long seed, final List<CustomSpawner> spawners, final boolean time,
                                 final CallbackInfo info) {
        final ServerLevel self = (ServerLevel)(Object)this;
        if (data == self.getLevelData() && dimension == self.dimension() && server == self.getServer() && storage != null && spawners != null) {
            GateMod.probe("moved constructor", () -> {});
        }
    }

    @Inject(method = "tick(Ljava/util/function/BooleanSupplier;)V", at = @At("HEAD"))
    private void gatemod$tick(final BooleanSupplier time, final CallbackInfo info) {
        if (time != null) {
            GateMod.probe("moved tick", () -> {});
        }
    }
}
