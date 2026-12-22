package blast.api;

import java.util.Collection;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;

/**
 * Loads or generates chunks without blocking a tick, and keeps them loaded while they are used.
 *
 * <pre>{@code
 * api.chunks().load(location, 3, ChunkAccess.Priority.NORMAL).thenCompose(chunks ->
 *     chunks.forEach(chunk -> count(chunk)).whenComplete((done, error) -> chunks.close()));
 * }</pre>
 */
public interface ChunkAccess {

    enum Priority {
        /** After the chunks that players need. */
        LOW,
        NORMAL,
        HIGH,
        /** Before almost everything else, for example if a player is waiting for the result. */
        URGENT
    }

    /** The position of a chunk. */
    record Position(int x, int z) {
        public static Position of(final Location location) {
            return new Position(location.getBlockX() >> 4, location.getBlockZ() >> 4);
        }
    }

    /**
     * Loads chunks in the given order. The future is completed when all of them are loaded, on the thread of one of their
     * regions. Cancel it to stop loading. As for {@link RegionTasks}, a ticking thread must not wait for it.
     */
    CompletableFuture<Chunks> load(World world, Collection<Position> positions, Priority priority);

    /** Loads the chunks in a square around the location, the nearest first. A radius of 0 is one chunk. */
    CompletableFuture<Chunks> load(Location center, int radius, Priority priority);

    /** Loaded chunks. They stay loaded until this is closed or the plugin is disabled, but do not tick because of it. */
    interface Chunks extends AutoCloseable {

        World world();

        Collection<Position> positions();

        /**
         * Runs code for each chunk in the region that owns it. Chunks of different regions run at the same time if the
         * plugin supports that. The future fails with the first exception.
         *
         * @throws IllegalStateException if this is closed
         */
        CompletableFuture<Void> forEach(Consumer<Chunk> code);

        boolean isClosed();

        /** Allows the server to unload the chunks. Actions of {@link #forEach} that did not run yet are cancelled. */
        @Override
        void close();
    }
}
