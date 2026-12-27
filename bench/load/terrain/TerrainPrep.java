package terrain;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.plugin.java.JavaPlugin;

public final class TerrainPrep extends JavaPlugin {
    private record Cell(int x, int z) {}
    private boolean started;

    private static void square(LinkedHashSet<Cell> cells, int x, int z, int radius) {
        for (int dz = -radius; dz <= radius; dz++)
            for (int dx = -radius; dx <= radius; dx++)
                cells.add(new Cell(x + dx, z + dz));
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof ConsoleCommandSender) || !Boolean.getBoolean("blast.bench.prepare") || started) return false;
        started = true;
        var world = Bukkit.getWorlds().getFirst();
        Thread.ofVirtual().start(() -> prepare(world));
        return true;
    }

    private void prepare(World world) {
        try {
            var cells = new LinkedHashSet<Cell>();
            // Flight starts within 8 blocks of origin, then 60 seconds at 5.6 blocks/s.
            square(cells, 0, 0, 34);
            int stride = Integer.getInteger("blast.bench.stride", 40);
            if (Boolean.getBoolean("blast.bench.crossing")) {
                for (int row = 2; row <= 4; row++)
                    for (int x = stride; x <= stride * 2; x++) square(cells, x, stride * row, 12);
            }
            for (int n : new int[] {25, 50, 60, 100}) {
                for (int i = 0; i < n; i++) {
                    int group = i * 100 / n;
                    if (group >= 30 && group < 90) square(cells, stride * (1 + i % 10), stride * (1 + i / 10), 12);
                }
            }
            var batch = new ArrayList<CompletableFuture<org.bukkit.Chunk>>();
            int done = 0;
            for (var cell : cells) {
                batch.add(world.getChunkAtAsync(cell.x, cell.z, true, false));
                if (batch.size() < 256 && done + batch.size() < cells.size()) continue;
                CompletableFuture.allOf(batch.toArray(CompletableFuture[]::new)).get(120, TimeUnit.SECONDS);
                for (var future : batch) if (future.join() == null) throw new IllegalStateException("Missing chunk");
                done += batch.size();
                batch.clear();
                if (done % 2048 == 0) getLogger().info("TERRAIN progress " + done + "/" + cells.size());
            }
            getLogger().info("TERRAIN ready " + done);
        } catch (Exception e) {
            getLogger().severe("TERRAIN failed " + e);
        }
    }
}
