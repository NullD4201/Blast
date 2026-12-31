package probe;

import ca.spottedleaf.moonrise.common.util.CoordinateUtils;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkHolderManager;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkHolderManager.HolderManagerRegionData;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.NewChunkHolder;
import it.unimi.dsi.fastutil.longs.Long2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.Set;
import org.bukkit.entity.Player;

/** Scratch queues only. Zero tick offset keeps the real holders' save order intact. */
final class SaveQueueCheck {
    // Isolated recovery fixture only. Consume permits for 60 ticks without modifying chunk data.
    static void pressure(RecoveryProbe plugin, Player player) throws Exception {
        var level = ((org.bukkit.craftbukkit.CraftWorld)player.getWorld()).getHandle();
        var manager = level.moonrise$getChunkTaskScheduler().chunkHolderManager;
        var field = ChunkHolderManager.class.getDeclaredField("saveBudget");
        field.setAccessible(true);
        var budget = (blast.region.WorldSaveBudget)field.get(manager);
        var start = counters();
        int[] tick = {0};
        long[][] after = {null};
        player.getScheduler().runAtFixedRate(plugin, task -> {
            if (++tick[0] <= 60) {
                long now = System.nanoTime();
                while (budget.admit(now, manager.size(), 40, 0)) {}
            } else if (tick[0] == 61) {
                after[0] = counters();
            } else if (tick[0] == 135) {
                task.cancel();
                var end = counters();
                long deferred = after[0][3] - start[3], resumed = end[2] - after[0][2];
                if (deferred <= 0 || resumed <= 0) throw new AssertionError("Missing deferral or save");
                plugin.getLogger().info("SAVE RESUMED deferrals=" + deferred + " laterSaves=" + resumed
                        + " late=" + (after[0][4] - start[4]));
            }
        }, null, 1, 1);
    }

    private static long[] counters() {
        return java.util.Arrays.stream(blast.region.AutosaveTrace.snapshot().split(" "))
                .mapToLong(Long::parseLong).toArray();
    }

    @SuppressWarnings("unchecked")
    private static Set<NewChunkHolder> queue(HolderManagerRegionData data) throws Exception {
        var field = HolderManagerRegionData.class.getDeclaredField("autoSaveQueue");
        field.setAccessible(true);
        return (Set<NewChunkHolder>)field.get(data);
    }

    static void verifyActive(Player player) throws Exception {
        var level = ((org.bukkit.craftbukkit.CraftWorld)player.getWorld()).getHandle();
        var field = ChunkHolderManager.class.getDeclaredField("saveBudget");
        field.setAccessible(true);
        var budget = field.get(level.moonrise$getChunkTaskScheduler().chunkHolderManager);
        var started = budget.getClass().getDeclaredField("started");
        started.setAccessible(true);
        synchronized (budget) {
            if (!started.getBoolean(budget)) throw new AssertionError("No autosave admissions");
        }
    }

    static void verify(Player player) throws Exception {
        var level = ((org.bukkit.craftbukkit.CraftWorld)player.getWorld()).getHandle();
        var manager = level.moonrise$getChunkTaskScheduler().chunkHolderManager;
        var field = ChunkHolderManager.class.getDeclaredField("saveBudget");
        field.setAccessible(true);
        if (field.get(manager) == null || level.paperConfig().chunks.autoSaveInterval.value() != 40)
            throw new AssertionError("Missing autosave configuration");
        int x = player.getLocation().getBlockX() >> 4, z = player.getLocation().getBlockZ() >> 4;
        var a = manager.getChunkHolder(x, z);
        var b = manager.getChunkHolder(x + 1, z);
        if (a == null || b == null) throw new AssertionError("Missing spawn holders");
        var left = new HolderManagerRegionData();
        var right = new HolderManagerRegionData();
        queue(left).add(a);
        queue(right).add(b);
        left.merge(right, 0);
        if (!queue(right).equals(Set.of(a, b))) throw new AssertionError("Lost merge entry");
        var byChunk = new Long2ReferenceOpenHashMap<HolderManagerRegionData>();
        var first = new HolderManagerRegionData();
        var second = new HolderManagerRegionData();
        byChunk.put(CoordinateUtils.getChunkKey(x, z), first);
        byChunk.put(CoordinateUtils.getChunkKey(x + 1, z), second);
        right.split(0, byChunk, new ReferenceOpenHashSet<>(byChunk.values()));
        if (!queue(first).equals(Set.of(a)) || !queue(second).equals(Set.of(b)))
            throw new AssertionError("Incorrect split ownership");
    }
}
