package blast.gate;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.bukkit.event.Event;

/** Events that must be called on the main thread, but are called on another thread. */
public final class AsyncEvents {

    private static final Logger LOGGER = LogManager.getLogger("Blast");
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();

    /** Whether the current thread calls an event that must not wait for the gate. */
    private static final ThreadLocal<Boolean> WITHOUT_GATE = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private AsyncEvents() {}

    public static boolean isWithoutGate() {
        return WITHOUT_GATE.get();
    }

    /**
     * Calls the event while holding the gate, so that its listeners may use the world. If the holder of the
     * gate waits for the current thread, the listeners run without it, and accessing the world fails.
     */
    public static void call(final Event event, final Runnable fire) {
        final GateOwner caller = GateOwners.caller();
        final GateOwner owner = caller == null ? GateOwner.PLATFORM : caller;
        if (!CompatGate.enterUnlessStuck(owner, 5L)) {
            LOGGER.warn("{} was called by {} on thread {}, which the server seems to be waiting for. Its listeners cannot access the world.",
                event.getEventName(), owner, Thread.currentThread().getName());
            final Boolean outer = WITHOUT_GATE.get();
            WITHOUT_GATE.set(Boolean.TRUE);
            try {
                fire.run();
            } finally {
                WITHOUT_GATE.set(outer);
            }
            return;
        }
        try {
            if (WARNED.add(owner.id + '/' + event.getEventName())) {
                LOGGER.info("{} is called by {} on thread {} instead of a region thread. Handling it like a synchronous event.",
                    event.getEventName(), owner, Thread.currentThread().getName());
            }
            fire.run();
        } finally {
            CompatGate.exit();
        }
    }
}
