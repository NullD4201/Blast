package org.bukkit.plugin;

import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventException;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.jetbrains.annotations.NotNull;

/**
 * Stores relevant information for plugin listeners
 */
public class RegisteredListener {

    private final Listener listener;
    private final EventPriority priority;
    private final Plugin plugin;
    private final EventExecutor executor;
    private final boolean ignoreCancelled;

    public RegisteredListener(@NotNull final Listener listener, @NotNull final EventExecutor executor, @NotNull final EventPriority priority, @NotNull final Plugin plugin, final boolean ignoreCancelled) {
        this.listener = listener;
        this.priority = priority;
        this.plugin = plugin;
        this.executor = executor;
        this.ignoreCancelled = ignoreCancelled;
    }

    /**
     * Gets the listener for this registration
     *
     * @return Registered Listener
     */
    @NotNull
    public Listener getListener() {
        return listener;
    }

    /**
     * Gets the plugin for this registration
     *
     * @return Registered Plugin
     */
    @NotNull
    public Plugin getPlugin() {
        return plugin;
    }

    /**
     * Gets the priority for this registration
     *
     * @return Registered Priority
     */
    @NotNull
    public EventPriority getPriority() {
        return priority;
    }

    /**
     * Calls the event executor
     *
     * @param event The event
     * @throws EventException If an event handler throws an exception.
     */
    public void callEvent(@NotNull final Event event) throws EventException {
        if (event instanceof Cancellable) {
            if (((Cancellable) event).isCancelled() && isIgnoringCancelled()) {
                return;
            }
        }
        // Blast start - compatibility gate
        blast.gate.GateOwner owner = this.gateOwner;
        if (owner == null) {
            this.gateOwner = owner = blast.gate.GateOwners.of(this.plugin);
        }
        final blast.impl.CauseNode cause = blast.impl.Causes.enter(owner);
        try {
            // listeners of asynchronous events already run concurrently with the main thread on other servers
            if (event.isAsynchronous() || blast.gate.AsyncEvents.isWithoutGate() || owner.parallel()) {
                executor.execute(listener, event);
                return;
            }
            blast.gate.CompatGate.enter(owner);
            try {
                executor.execute(listener, event);
            } finally {
                blast.gate.CompatGate.exit();
            }
        } finally {
            blast.impl.Causes.restore(cause);
        }
    }
    private blast.gate.GateOwner gateOwner;
    // Blast end - compatibility gate

    /**
     * Whether this listener accepts cancelled events
     *
     * @return True when ignoring cancelled events
     */
    public boolean isIgnoringCancelled() {
        return ignoreCancelled;
    }

    /**
     * Get the executor for this registration.
     *
     * @return executor
     */
    @NotNull
    public EventExecutor getExecutor() {
        return this.executor;
    }

    @Override
    public String toString() {
        return "RegisteredListener{"
            + "plugin=\"" + this.plugin.getName()
            + "\", listener=\"" + this.listener
            + "\", executor=\"" + this.executor
            + "\", priority=\"" + this.priority.name() + " (" + this.priority.getSlot() + ")"
            + "\", ignoringCancelled=" + this.ignoreCancelled
            + "}";
    }
}
