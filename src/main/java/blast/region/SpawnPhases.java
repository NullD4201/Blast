package blast.region;

/** Opt-in reduction of every-tick natural spawn attempts. Does not alter caps or explicit slower schedules. */
public final class SpawnPhases {
    public static final boolean ENABLED = Boolean.getBoolean("blast.region.phaseSpawns");

    private SpawnPhases() {}

    public static boolean due(long tick, int x, int z, int category) {
        // Rotate four groups. Adjacent chunks and consecutive categories start on different ticks.
        return ((tick + x + 3L * z + category) & 3L) == 0L;
    }
}
