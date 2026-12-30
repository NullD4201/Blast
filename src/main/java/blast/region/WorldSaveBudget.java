package blast.region;

/** One admission window per world, shared by its region ticks. Never holds a lock during I/O. */
public final class WorldSaveBudget {
    private static final long WINDOW_NS = 50_000_000L;
    private long windowStart;
    private int remaining;
    private boolean started;

    // Charge inspections as well as writes. Once overdue by a quarter interval (at most
    // a minute), fall back to the existing regional limit so a busy neighbour cannot starve us.
    public synchronized boolean admit(long now, int holders, long intervalTicks, long overdueTicks) {
        long spread = Math.clamp(intervalTicks / 4, 1L, 1200L);
        if (overdueTicks >= spread) return true;
        if (!started || now - windowStart >= WINDOW_NS) {
            started = true;
            windowStart = now;
            remaining = Math.max(8, (int)Math.ceilDiv((long)holders, spread));
        }
        if (remaining == 0) return false;
        --remaining;
        return true;
    }
}
