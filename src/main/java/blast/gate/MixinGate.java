package blast.gate;

import ca.spottedleaf.moonrise.common.util.TickThread;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Called by the methods that Mixins of mods add to Minecraft. {@code blast.mixin.MixinControl} inserts the calls. */
public final class MixinGate {

    private static final Logger LOGGER = LogManager.getLogger("Blast");
    private static final Map<String, GateOwner> OWNERS = new ConcurrentHashMap<>();
    private static final Map<String, GateOwner> FORCED = new ConcurrentHashMap<>();

    private MixinGate() {}

    /** Enters the gate unless the mod supports regions. */
    public static boolean enter(final String mod) {
        if (!TickThread.isTickThread()) {
            return false;
        }
        GateOwner owner = OWNERS.get(mod);
        if (owner == null) {
            owner = GateOwners.mod(mod);
            if (owner == null) {
                return false; // Minecraft is used before the mods are known
            }
            OWNERS.put(mod, owner);
        }
        return !owner.parallel() && enter(owner);
    }

    /** Enters the gate even if the mod supports regions, because a rule asks for it. */
    public static boolean enterAlways(final String mod) {
        return TickThread.isTickThread() && enter(FORCED.computeIfAbsent(mod, id -> {
            final GateOwner owner = new GateOwner(GateOwner.Kind.MOD, id, "");
            owner.setParallel(false, "mixins.yml");
            return owner;
        }));
    }

    private static boolean enter(final GateOwner owner) {
        // the method may run while its caller holds a lock that the holder of the gate needs
        // longer than other threads that the holder may be waiting for, so that those give up first
        if (CompatGate.enterUnlessStuck(owner, 10L)) {
            return true;
        }
        LOGGER.warn("A Mixin of {} runs without the compatibility gate, because the holder of the gate seems to be waiting for this thread", owner, new Throwable("Stack trace"));
        return false;
    }

    public static void exit(final boolean entered) {
        if (entered) {
            CompatGate.exit();
        }
    }
}
