package blast.api;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;

/**
 * Listens to an event until something happens.
 *
 * <pre>{@code
 * api.on(BlockBreakEvent.class)
 *     .where(event -> event.getPlayer().equals(player))
 *     .limit(3)
 *     .expire(Duration.ofMinutes(1))
 *     .run(event -> event.setDropItems(false));
 * }</pre>
 *
 * <p>Every method returns a new object, so one can be the base of several others. All listeners are removed when the plugin is
 * disabled.</p>
 */
public interface EventFlow<E extends Event> {

    EventFlow<E> priority(EventPriority priority);

    /** Skips events that another listener cancelled before. */
    EventFlow<E> ignoreCancelled();

    /** Only events that match. Several conditions have to match all. */
    EventFlow<E> where(Predicate<? super E> condition);

    /** Only events with a matching cause, see {@link EventCause#current()}. */
    EventFlow<E> cause(Predicate<EventCause> condition);

    /** Stops after this number of matching events. */
    EventFlow<E> limit(int count);

    /** Stops after this time, which starts with {@link #run} or {@link #next}. */
    EventFlow<E> expire(Duration time);

    /** Starts to listen. */
    Registration run(Consumer<? super E> handler);

    /**
     * Waits for one matching event. The event can only be changed by actions that run at once, such as {@code thenAccept} before
     * it happens. The future fails with a {@link java.util.concurrent.TimeoutException} after the time of {@link #expire}. Cancel
     * it to stop listening.
     */
    CompletableFuture<E> next();
}
