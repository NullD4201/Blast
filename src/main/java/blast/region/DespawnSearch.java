package blast.region;

/** Lower bound for the squared distance used by the unbounded mob despawn lookup. */
public final class DespawnSearch {
    public static final boolean ENABLED = Boolean.getBoolean("blast.region.pruneDespawn");

    private DespawnSearch() {}

    public static boolean outside(double dx, double dz, double best) {
        // dy² is nonnegative. An equal distance cannot replace the first eligible player.
        return dx * dx + dz * dz >= best;
    }
}
