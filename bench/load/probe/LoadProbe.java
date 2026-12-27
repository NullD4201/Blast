package loadprobe;

import io.papermc.paper.threadedregions.RegionizedServer;
import io.papermc.paper.threadedregions.TickRegionScheduler.RegionScheduleHandle;
import java.util.Arrays;
import java.util.Locale;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.plugin.java.JavaPlugin;

public final class LoadProbe extends JavaPlugin {
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof ConsoleCommandSender)) return false;
        long now = System.nanoTime();
        sample("global", RegionizedServer.getGlobalTickData(), now);
        sample("busy", blast.region.RegionStats.current(), now);
        return true;
    }

    private void sample(String type, RegionScheduleHandle handle, long now) {
        var report = handle.getTickReport5s(now);
        var mspt = handle.getMSPTData5s();
        if (report == null || mspt == null || mspt.rawData().length == 0) return;
        long[] nanos = mspt.rawData().clone();
        Arrays.sort(nanos);
        getLogger().info(String.format(Locale.ROOT,
            "LOAD %s tps=%.3f p95=%.3f ticks=%d", type, report.tpsData().segmentAll().average(),
            nanos[(int) Math.ceil(.95 * nanos.length) - 1] / 1e6, nanos.length));
    }
}
