import blast.region.SpawnPhases;

public final class SpawnPhasesTest {
    public static void main(String[] args) {
        if (SpawnPhases.ENABLED != Boolean.parseBoolean(args[0])) throw new AssertionError("option");
        int checks = 0;
        for (int x : new int[]{Integer.MIN_VALUE, -78, -1, 0, 12, Integer.MAX_VALUE}) {
            for (int z = -16; z <= 16; ++z) {
                for (int category = 0; category < 8; ++category) {
                    for (long start : new long[]{Long.MIN_VALUE, -1L, 0L, 42L, Long.MAX_VALUE}) {
                        int hits = 0;
                        for (int i = 0; i < 4; ++i) {
                            if (!SpawnPhases.due(start + i, x, z, category)) continue;
                            ++hits;
                            if (SpawnPhases.due(start + i, x + 1, z, category)
                                    || SpawnPhases.due(start + i, x, z + 1, category)
                                    || SpawnPhases.due(start + i, x, z, category + 1)) throw new AssertionError("phase collision");
                        }
                        if (hits != 1) throw new AssertionError("frequency");
                        ++checks;
                    }
                }
            }
        }
        System.out.println(checks + " cycles checked, enabled=" + SpawnPhases.ENABLED);
    }
}
