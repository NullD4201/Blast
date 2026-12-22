package blast.region;

import ca.spottedleaf.common.time.TickData;
import io.papermc.paper.threadedregions.RegionizedServer;
import io.papermc.paper.threadedregions.TickRegionScheduler;
import io.papermc.paper.threadedregions.TickRegionScheduler.RegionScheduleHandle;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.jspecify.annotations.Nullable;

/**
 * Tick statistics for callers that expect one server wide value.
 *
 * <p>On a region thread the values are those of that region. Everywhere else they are those of the slowest region,
 * so that plugins which poll the TPS from their own threads notice lag wherever it happens.</p>
 */
public final class RegionStats {

    private static volatile @Nullable RegionScheduleHandle slowest;

    private RegionStats() {}

    /** Called once per second by the global tick. */
    public static void updateSlowest(final MinecraftServer server) {
        final long now = System.nanoTime();
        final RegionScheduleHandle[] found = new RegionScheduleHandle[1];
        final double[] load = new double[] { -1.0 };
        for (final ServerLevel level : server.getAllLevels()) {
            level.regioniser.computeForAllRegionsUnsynchronised(region -> {
                final RegionScheduleHandle handle = region.getData().getRegionSchedulingHandle();
                final TickData.TickReportData report = handle.getTickReport5s(now);
                if (report == null) {
                    return;
                }
                final double time = report.timePerTickData().segmentAll().average();
                if (time > load[0]) {
                    load[0] = time;
                    found[0] = handle;
                }
            });
        }
        slowest = found[0];
    }

    public static int countTickingBlockEntities(final ServerLevel world) {
        final int[] count = new int[1];
        world.regioniser.computeForAllRegionsUnsynchronised(region -> count[0] += region.getData().getWorldData().getTickingBlockEntityCount());
        return count[0];
    }

    public static RegionScheduleHandle current() {
        if (TickRegionScheduler.getCurrentRegion() != null) {
            return TickRegionScheduler.getCurrentRegion().getData().getRegionSchedulingHandle();
        }
        final RegionScheduleHandle ret = slowest;
        return ret == null ? RegionizedServer.getGlobalTickData() : ret;
    }

    /** Average TPS of the last 5 seconds, 1 minute, 5 minutes and 15 minutes. */
    public static double[] tps() {
        final RegionScheduleHandle handle = current();
        final long now = System.nanoTime();
        return new double[] {
            tps(handle.getTickReport5s(now)), tps(handle.getTickReport1m(now)),
            tps(handle.getTickReport5m(now)), tps(handle.getTickReport15m(now))
        };
    }

    private static double tps(final TickData.@Nullable TickReportData report) {
        return report == null ? TickRegionScheduler.TICK_RATE : report.tpsData().segmentAll().average();
    }

    /** Average time per tick over the last 5 seconds, in nanoseconds. */
    public static double averageTickNanos() {
        final TickData.TickReportData report = current().getTickReport5s(System.nanoTime());
        return report == null ? 0.0 : report.timePerTickData().segmentAll().average();
    }
}
