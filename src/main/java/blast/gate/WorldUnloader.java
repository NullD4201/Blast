package blast.gate;

import java.io.IOException;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;

/** Closes a world while the server keeps running. */
public final class WorldUnloader {

    private WorldUnloader() {}

    public static void unload(final ServerLevel world, final boolean save) throws IOException {
        final var manager = world.moonrise$getChunkTaskScheduler().chunkHolderManager;
        if (save) {
            new org.bukkit.event.world.WorldSaveEvent(world.getWorld()).callEvent();
            world.saveLevelData(true);
            NeoForge.EVENT_BUS.post(new LevelEvent.Save(world));
        }
        // no region may tick between the end of chunk loading and the save
        CompatGate.ownRegions(world, null);
        manager.close(false, true, true, false, false);
        CompatGate.retire(world, () -> manager.close(save, true, false, false, false));
        manager.close(false, true, false, true, false);
        world.getChunkSource().getDataStorage().close();
        NeoForge.EVENT_BUS.post(new LevelEvent.Unload(world));
    }
}
