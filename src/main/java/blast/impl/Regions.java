package blast.impl;

import blast.api.RegionInfo;
import ca.spottedleaf.common.time.TickData;
import ca.spottedleaf.moonrise.common.util.CoordinateUtils;
import ca.spottedleaf.moonrise.common.util.TickThread;
import io.papermc.paper.threadedregions.ThreadedRegionizer.ThreadedRegion;
import io.papermc.paper.threadedregions.TickRegionScheduler;
import io.papermc.paper.threadedregions.TickRegions;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.entity.Entity;
import org.jspecify.annotations.Nullable;

final class Regions implements RegionInfo {

    static final Regions INSTANCE = new Regions();

    @Override
    public boolean isOwned(final Location location) {
        return TickThread.isTickThreadFor(Tasks.level(location), location.getBlockX() >> 4, location.getBlockZ() >> 4);
    }

    @Override
    public boolean isOwned(final World world, final int chunkX, final int chunkZ) {
        return TickThread.isTickThreadFor(((CraftWorld) world).getHandle(), chunkX, chunkZ);
    }

    @Override
    public boolean isOwned(final Entity entity) {
        return TickThread.isTickThreadFor(((CraftEntity) entity).getHandleRaw());
    }

    @Override
    public Optional<Region> at(final Location location) {
        final ServerLevel level = Tasks.level(location);
        final var region = level.regioniser.getRegionAtSynchronised(location.getBlockX() >> 4, location.getBlockZ() >> 4);
        return region == null ? Optional.empty() : Optional.ofNullable(describe(level, region));
    }

    @Override
    public List<Region> in(final World world) {
        final ServerLevel level = ((CraftWorld) world).getHandle();
        final List<Region> result = new ArrayList<>();
        level.regioniser.computeForAllRegions(region -> {
            final Region described = describe(level, region);
            if (described != null) {
                result.add(described);
            }
        });
        return List.copyOf(result);
    }

    /** The chunk closest to the average position. {@link ThreadedRegion#getCenterChunk} may return one at the edge. */
    private static @Nullable ChunkPos center(final ThreadedRegion<TickRegions.TickRegionData, TickRegions.TickRegionSectionData> region) {
        final LongArrayList chunks = region.getOwnedChunks();
        double x = 0.0;
        double z = 0.0;
        for (int i = 0; i < chunks.size(); i++) {
            x += (double) CoordinateUtils.getChunkX(chunks.getLong(i)) / chunks.size();
            z += (double) CoordinateUtils.getChunkZ(chunks.getLong(i)) / chunks.size();
        }
        ChunkPos closest = null;
        double distance = Double.MAX_VALUE;
        for (int i = 0; i < chunks.size(); i++) {
            final int chunkX = CoordinateUtils.getChunkX(chunks.getLong(i));
            final int chunkZ = CoordinateUtils.getChunkZ(chunks.getLong(i));
            final double current = (chunkX - x) * (chunkX - x) + (chunkZ - z) * (chunkZ - z);
            if (current < distance) {
                distance = current;
                closest = new ChunkPos(chunkX, chunkZ);
            }
        }
        return closest;
    }

    private static @Nullable Region describe(final ServerLevel level, final ThreadedRegion<TickRegions.TickRegionData, TickRegions.TickRegionSectionData> region) {
        final TickRegions.TickRegionData data = region.getData();
        final ChunkPos center = center(region);
        if (center == null) {
            return null; // all of its chunks were unloaded
        }
        final TickData.TickReportData report = data.getRegionSchedulingHandle().getTickReport5s(System.nanoTime());
        final TickRegions.RegionStats stats = data.getRegionStats();
        return new Region(data.id, level.getWorld(), center.x(), center.z(),
            report == null ? TickRegionScheduler.TICK_RATE : report.tpsData().segmentAll().average(),
            report == null ? 0.0 : report.timePerTickData().segmentAll().average() / 1.0E6,
            stats.getPlayerCount(), stats.getEntityCount(), stats.getChunkCount());
    }
}
