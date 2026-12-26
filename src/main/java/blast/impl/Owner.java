package blast.impl;

import blast.api.Registration;
import blast.gate.CompatGate;
import blast.gate.GateOwner;
import ca.spottedleaf.moonrise.common.util.TickThread;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import net.minecraft.world.entity.Mob;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;

/** A plugin or mod that uses the API, and everything that it registered. */
public final class Owner {

    static final Logger LOGGER = LogManager.getLogger("Blast");

    final GateOwner gate;
    final @Nullable Plugin plugin;
    private final Set<Registration> registrations = ConcurrentHashMap.newKeySet();
    /** Mobs with goals, behaviours or path operators of this owner. */
    final Set<Mob> mobs = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private volatile boolean closed;

    Owner(final GateOwner gate, final @Nullable Plugin plugin) {
        this.gate = gate;
        this.plugin = plugin;
    }

    boolean isClosed() {
        return this.closed;
    }

    void checkEnabled() {
        if (this.closed) {
            throw new IllegalStateException(this + " is disabled");
        }
    }

    /** @param remove called once, either by the owner or when the plugin is disabled */
    Registration register(final Runnable remove) {
        this.checkEnabled();
        final Registration registration = new Registration() {
            @Override
            public void cancel() {
                if (Owner.this.registrations.remove(this)) {
                    remove.run();
                }
            }
        };
        this.registrations.add(registration);
        if (this.closed) {
            registration.cancel();
        }
        return registration;
    }

    void close() {
        this.closed = true;
        for (final Registration registration : List.copyOf(this.registrations)) {
            try {
                registration.cancel();
            } catch (final Throwable thr) {
                LOGGER.error("Could not remove a registration of {}", this, thr);
            }
        }
        final List<Mob> mobs;
        synchronized (this.mobs) {
            mobs = new ArrayList<>(this.mobs);
            this.mobs.clear();
        }
        for (final Mob mob : mobs) {
            MobAIs.removeAll(mob, this);
        }
        PlayerViews.removeAll(this);
    }

    /** Runs code of the plugin or mod, in the compatibility gate if it needs that. */
    <T> T call(final Supplier<T> code) {
        final CauseNode previous = Causes.enter(this.gate);
        // other threads must not wait for the gate, because its holder may be waiting for them
        final boolean gated = !this.gate.parallel() && TickThread.isTickThread();
        try {
            if (gated) {
                CompatGate.enter(this.gate);
            }
            try {
                return code.get();
            } finally {
                if (gated) {
                    CompatGate.exit();
                }
            }
        } finally {
            Causes.restore(previous);
        }
    }

    void run(final Runnable code) {
        this.call(() -> {
            code.run();
            return null;
        });
    }

    @Override
    public String toString() {
        return this.gate.toString();
    }
}
