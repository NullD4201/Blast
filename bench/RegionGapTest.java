import blast.BlastConfig;
import io.papermc.paper.threadedregions.ThreadedRegionizer;

/** Reproduce a temporary bridge across a gap between two protected footprints. */
public final class RegionGapTest {
    static void scenario(int shift, int gap, boolean diagonal, boolean safe) {
        int radius = Math.max(1, 8 >> shift);
        int side = 1 << shift;
        int distance = 2 * radius + gap;
        int x = -13 * side, z = -7 * side;
        int dx = distance * side, dz = diagonal ? dx : 0;
        var map = new ThreadedRegionizer<RegionTest.Data, RegionTest.Section>(
            1, 0.0, radius, 1, shift, null, new RegionTest.Callbacks());
        map.addChunk(x, z);
        map.addChunk(x + dx, z + dz);
        RegionTest.settle();
        boolean separate = !safe && gap > 1;
        RegionTest.check(RegionTest.LIVE.size() == (separate ? 2 : 1), "initial");
        for (int i = 1; i < distance; i++) map.addChunk(x + i*side, z + (diagonal ? i*side : 0));
        RegionTest.settle();
        RegionTest.check(RegionTest.LIVE.size() == 1, "bridge");
        for (int i = 1; i < distance; i++) map.removeChunk(x + i*side, z + (diagonal ? i*side : 0));
        RegionTest.settle();
        boolean expectSplit = separate && (Boolean.getBoolean("blast.region.splitGaps") || gap > radius);
        RegionTest.check(RegionTest.LIVE.size() == (expectSplit ? 2 : 1), "after bridge removal");
        for (int anchor = 0; anchor <= 1; anchor++) {
            int cx = x + anchor * dx, cz = z + anchor * dz;
            var owner = map.getRegionAtUnsynchronised(cx, cz);
            RegionTest.check(owner != null, "missing owner");
            for (int i = -radius; i <= radius; i++) for (int j = -radius; j <= radius; j++)
                RegionTest.check(owner == map.getRegionAtUnsynchronised(cx + i*side, cz + j*side), "broken halo");
        }
        map.removeChunk(x,z);
        map.removeChunk(x + dx,z + dz);
        RegionTest.settle();
        RegionTest.check(RegionTest.LIVE.isEmpty(), "leaked region");
    }

    public static void main(String[] args) {
        int checks = 0;
        for (boolean safe : new boolean[]{false,true}) {
            BlastConfig.regionThreading = !safe;
            for (int shift = 1; shift <= 4; shift++) for (int gap = 0; gap <= 5; gap++)
                for (boolean diagonal : new boolean[]{false,true}) {
                    scenario(shift, gap, diagonal, safe);
                    checks++;
                }
        }
        System.out.println("Region gaps checked: " + checks);
    }
}
