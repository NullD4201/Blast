package blast.region;

/** Optional benchmark counters shared by all worlds. Only the final reduction takes the lock. */
public final class AutosaveTrace {
    public static final boolean ENABLED = Boolean.getBoolean("blast.bench.traceAutosave");
    private static long calls, inspected, saved, deferred, overdue, elapsedNs, maxElapsedNs;

    private AutosaveTrace() {}

    /** One completed region call. A non-null save stat does not imply a completed disk write. */
    public static synchronized void record(int checked, int writes, boolean blocked, int late, long nanos) {
        ++calls;
        inspected += checked;
        saved += writes;
        if (blocked) ++deferred;
        overdue += late;
        elapsedNs += nanos;
        maxElapsedNs = Math.max(maxElapsedNs, nanos);
    }

    /** Cumulative since launch. The last value is a high-water mark, not an interval maximum. */
    public static synchronized String snapshot() {
        return calls + " " + inspected + " " + saved + " " + deferred + " " + overdue
            + " " + elapsedNs + " " + maxElapsedNs;
    }
}
