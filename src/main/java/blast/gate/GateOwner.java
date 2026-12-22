package blast.gate;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/** A plugin or mod, how its code is run, and how much time it spends in the compatibility gate. */
public final class GateOwner {

    public enum Kind { PLATFORM, PLUGIN, MOD }

    /** Minecraft, NeoForge and the server itself. Never gated. */
    public static final GateOwner PLATFORM = new GateOwner(Kind.PLATFORM, "minecraft", "");

    public final Kind kind;
    public final String id;
    public final String version;

    private volatile boolean parallel;
    /** Used by {@link blast.impl.Causes}. */
    public volatile blast.impl.@org.jspecify.annotations.Nullable CauseNode cause;
    /** Why it is parallel or serial, shown by /blast threads. */
    private volatile String reason = "";

    public final LongAdder calls = new LongAdder();
    public final LongAdder heldNanos = new LongAdder();
    public final LongAdder waitedNanos = new LongAdder();
    public final LongAdder borrowedRegions = new LongAdder();
    public final LongAdder borrowNanos = new LongAdder();
    /** Accesses to another region from code that did not enter the gate first. */
    public final LongAdder escalations = new LongAdder();
    public final AtomicLong longestHold = new AtomicLong();

    GateOwner(final Kind kind, final String id, final String version) {
        this.kind = kind;
        this.id = id;
        this.version = version;
        this.parallel = kind == Kind.PLATFORM;
    }

    public boolean parallel() {
        return this.parallel;
    }

    public String reason() {
        return this.reason;
    }

    void setParallel(final boolean parallel, final String reason) {
        this.parallel = parallel;
        this.reason = reason;
    }

    void held(final long nanos) {
        this.calls.increment();
        this.heldNanos.add(nanos);
        if (nanos > this.longestHold.get()) {
            this.longestHold.accumulateAndGet(nanos, Math::max);
        }
    }

    void waited(final long nanos) {
        this.waitedNanos.add(nanos);
    }

    void borrowed(final long nanos) {
        this.borrowedRegions.increment();
        this.borrowNanos.add(nanos);
    }

    public void resetStats() {
        this.calls.reset();
        this.heldNanos.reset();
        this.waitedNanos.reset();
        this.borrowedRegions.reset();
        this.borrowNanos.reset();
        this.escalations.reset();
        this.longestHold.set(0L);
    }

    @Override
    public String toString() {
        return this.kind == Kind.PLUGIN ? "plugin " + this.id : this.kind == Kind.MOD ? "mod " + this.id : this.id;
    }
}
