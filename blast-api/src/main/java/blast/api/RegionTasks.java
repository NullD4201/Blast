package blast.api;

import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import org.bukkit.Location;
import org.bukkit.entity.Entity;

/**
 * Runs code in the region that owns a location or an entity.
 *
 * <p>If the calling thread owns it already, the code runs at once. Otherwise it runs in the next tick of the region. All
 * methods return a future with the result. Dependent actions of the future, such as {@code thenAccept}, run on the thread
 * of the region, right after the code.</p>
 *
 * <p>The futures fail with an {@link IllegalStateException} when a thread that ticks a region waits for one that is not
 * completed, because the other region may be waiting for this one. Use {@code thenAccept} or {@code thenCompose} instead.</p>
 *
 * <p>Tasks that did not run yet are cancelled when the plugin is disabled.</p>
 */
public interface RegionTasks {

    /** Calculates something in the region of the location. The chunk is not necessarily loaded, see {@link ChunkAccess}. */
    <T> CompletableFuture<T> call(Location location, Supplier<T> code);

    /** Runs code in the region of the location. */
    default CompletableFuture<Void> run(final Location location, final Runnable code) {
        return this.call(location, empty(code));
    }

    /** The same after some ticks of the region. The code never runs at once. */
    <T> CompletableFuture<T> callLater(Location location, long ticks, Supplier<T> code);

    default CompletableFuture<Void> runLater(final Location location, final long ticks, final Runnable code) {
        return this.callLater(location, ticks, empty(code));
    }

    /** Runs code every {@code period} ticks until the registration is cancelled. */
    Registration repeat(Location location, long delay, long period, Runnable code);

    /**
     * Calculates something in the region of the entity. The task follows the entity to other regions and worlds. The future
     * fails with a {@link java.util.concurrent.CancellationException} if the entity is removed or unloaded, or the player
     * leaves, first.
     */
    <T> CompletableFuture<T> call(Entity entity, Supplier<T> code);

    /** Runs code in the region of the entity, see {@link #call(Entity, Supplier)}. */
    default CompletableFuture<Void> run(final Entity entity, final Runnable code) {
        return this.call(entity, empty(code));
    }

    /** The same after some ticks of the entity. The code never runs at once. */
    <T> CompletableFuture<T> callLater(Entity entity, long ticks, Supplier<T> code);

    default CompletableFuture<Void> runLater(final Entity entity, final long ticks, final Runnable code) {
        return this.callLater(entity, ticks, empty(code));
    }

    /**
     * Runs code every {@code period} ticks until the registration is cancelled or the entity is removed or unloaded.
     *
     * @param removed called once if the entity is removed or unloaded first
     */
    Registration repeat(Entity entity, long delay, long period, Runnable code, Runnable removed);

    default Registration repeat(final Entity entity, final long delay, final long period, final Runnable code) {
        return this.repeat(entity, delay, period, code, () -> { });
    }

    /** Runs code in the global tick, which changes the time, the weather, game rules and the world border. */
    <T> CompletableFuture<T> callGlobal(Supplier<T> code);

    default CompletableFuture<Void> runGlobal(final Runnable code) {
        return this.callGlobal(empty(code));
    }

    private static Supplier<Void> empty(final Runnable code) {
        return () -> {
            code.run();
            return null;
        };
    }
}
