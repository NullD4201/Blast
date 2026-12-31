import blast.BlastConfig;
import ca.spottedleaf.moonrise.common.util.CoordinateUtils;
import io.papermc.paper.threadedregions.ThreadedRegionizer;
import java.util.HashSet;
import java.util.Set;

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

    // Model the observed +/-18 chunk transect as a square, not an exact ticket trace.
    static final int EDGE = 18;

    static void verify(ThreadedRegionizer<RegionTest.Data, RegionTest.Section> map,
                       Set<Long> chunks, int shift, int owners, String stage, int... centres) {
        RegionTest.settle();
        RegionTest.check(RegionTest.LIVE.size() == owners, stage + " owner count");
        var missing = new HashSet<>(chunks);
        for (var data : RegionTest.LIVE) {
            for (long key : data.region.getOwnedChunks()) {
                RegionTest.check(missing.remove(key), stage + " duplicate or stale registration");
                RegionTest.check(map.getRegionAtUnsynchronised((int)key, (int)(key >> 32)) == data.region,
                    stage + " wrong owner");
            }
        }
        RegionTest.check(missing.isEmpty(), stage + " lost registrations");
        int radius = 8 >> shift;
        for (int cx : centres) {
            var owner = map.getRegionAtUnsynchronised(cx, 0);
            RegionTest.check(owner != null, stage + " missing centre");
            for (int i = ((cx - EDGE) >> shift) - radius; i <= ((cx + EDGE) >> shift) + radius; i++)
                for (int j = (-EDGE >> shift) - radius; j <= (EDGE >> shift) + radius; j++)
                    RegionTest.check(map.getRegionAtUnsynchronised(i << shift, j << shift) == owner,
                        stage + " broken protection");
        }
    }

    static void footprint(int shift, int blocks, boolean safe) {
        // Recalculate immediately to isolate geometry. Production also depends on
        // dead-section thresholds or the delayed recheckLinks pass.
        int stride = blocks / 16;
        var map = new ThreadedRegionizer<RegionTest.Data, RegionTest.Section>(
            1, 0.0, 8 >> shift, 1, shift, null, new RegionTest.Callbacks());
        var chunks = new HashSet<Long>();
        for (int centre : new int[]{0, stride})
            for (int x = centre - EDGE; x <= centre + EDGE; x++)
                for (int z = -EDGE; z <= EDGE; z++)
                    if (chunks.add(CoordinateUtils.getChunkKey(x, z))) map.addChunk(x, z);
        String id = "grid=" + shift + " blocks=" + blocks + " safe=" + safe;
        boolean separate = !safe && (blocks == 960 || (blocks == 896 && shift == 1));
        verify(map, chunks, shift, separate ? 2 : 1, id + " initial", 0, stride);
        int bridgeZ = EDGE + 1;
        for (int round = 0; round < 2; round++) {
            for (int x = 0; x <= stride; x++) {
                chunks.add(CoordinateUtils.getChunkKey(x, bridgeZ));
                map.addChunk(x, bridgeZ);
            }
            verify(map, chunks, shift, 1, id + " bridge " + round, 0, stride);
            for (int x = 0; x <= stride; x++) {
                chunks.remove(CoordinateUtils.getChunkKey(x, bridgeZ));
                map.removeChunk(x, bridgeZ);
            }
            boolean split = separate && Boolean.getBoolean("blast.region.splitGaps");
            verify(map, chunks, shift, split ? 2 : 1, id + " restored " + round, 0, stride);
        }
        // Preserve shared registrations in the overlapping 320-block case.
        for (int x = -EDGE; x <= EDGE && x < stride - EDGE; x++)
            for (int z = -EDGE; z <= EDGE; z++) {
                chunks.remove(CoordinateUtils.getChunkKey(x, z));
                map.removeChunk(x, z);
            }
        verify(map, chunks, shift, 1, id + " right only", stride);
        for (long key : chunks) map.removeChunk((int)key, (int)(key >> 32));
        verify(map, Set.of(), shift, 0, id + " removed");
    }

    public static void main(String[] args) {
        int checks = 0;
        int footprints = 0;
        for (boolean safe : new boolean[]{false,true}) {
            BlastConfig.regionThreading = !safe;
            for (int shift : new int[]{1, 2}) for (int blocks : new int[]{320, 640, 896, 960}) {
                footprint(shift, blocks, safe);
                footprints++;
            }
            for (int shift = 1; shift <= 4; shift++) for (int gap = 0; gap <= 5; gap++)
                for (boolean diagonal : new boolean[]{false,true}) {
                    scenario(shift, gap, diagonal, safe);
                    checks++;
                }
        }
        System.out.println("Region gaps checked: " + checks);
        System.out.println("Hub footprints checked: " + footprints);
    }
}
