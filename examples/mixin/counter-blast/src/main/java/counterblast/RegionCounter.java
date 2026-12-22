package counterblast;

import blast.threads.RegionLocal;

/** A class of its own, because RegionLocal does not exist on other servers. */
public final class RegionCounter {

    private static final RegionLocal<Integer> TICKS = RegionLocal.create(() -> 0, Integer::sum);

    private RegionCounter() {}

    public static int next() {
        final int ticks = TICKS.get() + 1;
        TICKS.set(ticks);
        return ticks;
    }
}
