package blast.api;

import java.util.List;
import java.util.Optional;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;

/** The regions of the server. Everything can be read from any thread, but may be outdated right after that. */
public interface RegionInfo {

    /** Whether the current thread may access blocks and entities at the location. */
    boolean isOwned(Location location);

    /** Whether the current thread may access the chunk. */
    boolean isOwned(World world, int chunkX, int chunkZ);

    /** Whether the current thread may access the entity. */
    boolean isOwned(Entity entity);

    /** The region at the location, or nothing if no chunk around it is loaded. */
    Optional<Region> at(Location location);

    /** All regions of a world. */
    List<Region> in(World world);

    /**
     * A region at the time of the call.
     *
     * @param id identifies the region until it is merged into another one
     * @param centerChunkX the loaded chunk closest to the middle of the region
     * @param centerChunkZ the loaded chunk closest to the middle of the region
     * @param tps ticks per second, over the last five seconds
     * @param tickMillis average time per tick in milliseconds, over the last five seconds
     */
    record Region(long id, World world, int centerChunkX, int centerChunkZ, double tps, double tickMillis, int players, int entities, int chunks) {
    }
}
