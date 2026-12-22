package blast.api;

import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import org.bukkit.entity.Player;

/**
 * Who or what caused the code that is running, from the first cause to the last one. For example, when TNT that a player
 * lit destroys a block, the causes are the player, the flint and steel, and the primed TNT.
 *
 * <p>Causes are recorded while the server runs, never guessed. The list is empty if nothing is known. It starts later if
 * the first causes are unknown, for example with the TNT if it was lit before the server was restarted.</p>
 */
public final class EventCause {

    private static final EventCause UNKNOWN = new EventCause(List.of());

    private final List<Cause> causes;

    private EventCause(final List<Cause> causes) {
        this.causes = causes;
    }

    /**
     * The cause of the code that is running on this thread. In a listener that is the cause of the event, and in a task
     * the cause of the code that scheduled it. The plugin or mod that asks is not part of it.
     */
    public static EventCause current() {
        final List<Cause> causes = BlastProvider.get().causes();
        return causes.isEmpty() ? UNKNOWN : new EventCause(List.copyOf(causes));
    }

    public boolean isUnknown() {
        return this.causes.isEmpty();
    }

    /** All causes, the first one first. */
    public List<Cause> all() {
        return this.causes;
    }

    /** Where it all started. */
    public Optional<Cause> root() {
        return this.causes.isEmpty() ? Optional.empty() : Optional.of(this.causes.getFirst());
    }

    /** The cause closest to the event. */
    public Optional<Cause> direct() {
        return this.causes.isEmpty() ? Optional.empty() : Optional.of(this.causes.getLast());
    }

    /** The matching cause closest to the event. */
    public Optional<Cause> last(final Predicate<Cause> filter) {
        return this.causes.reversed().stream().filter(filter).findFirst();
    }

    public Optional<Cause> last(final Cause.Kind kind) {
        return this.last(cause -> cause.kind() == kind);
    }

    public boolean has(final Cause.Kind kind) {
        return this.last(kind).isPresent();
    }

    /** The player closest to the event who is still online. */
    public Optional<Player> player() {
        return this.last(cause -> cause.player() != null).map(Cause::player);
    }

    @Override
    public String toString() {
        return this.causes.isEmpty() ? "unknown" : this.causes.toString();
    }
}
