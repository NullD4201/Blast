import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import jdk.jfr.consumer.RecordingFile;

/** Inclusive counts. One sample may include multiple callers, each counted once. */
public final class DenseSamples {
    public static void main(String[] args) throws Exception {
        for (var input : args) {
            var dir = Path.of(input);
            var text = Files.readString(dir.resolve("console.txt"), java.nio.charset.StandardCharsets.ISO_8859_1);
            var start = JfrSummary.boundary(text, "START");
            var end = JfrSummary.boundary(text, "END");
            var counts = new HashMap<String, int[]>();
            try (var file = new RecordingFile(dir.resolve("waits.jfr"))) {
                while (file.hasMoreEvents()) {
                    var e = file.readEvent();
                    if (!e.getEventType().getName().equals("jdk.ExecutionSample") || e.getStackTrace() == null
                            || e.getStartTime().isBefore(start) || !e.getStartTime().isBefore(end)) continue;
                    int bin = Duration.between(start, e.getStartTime()).getSeconds() < 30 ? 0 : 1;
                    var seen = new HashSet<String>();
                    seen.add("all");
                    for (var frame : e.getStackTrace().getFrames()) {
                        String method = JfrSummary.method(frame);
                        for (String key : new String[]{"NaturalSpawner.spawnForChunk", "BiomeManager.getBiome",
                                "ServerChunkCache.getChunkFallback", "ServerLevel.optimiseRandomTick",
                                "RegionizedPlayerChunkLoader", "LevelTicks.sortContainersToTick",
                                "LevelChunk$RebindableTickingBlockEntityWrapper.tick", "ChunkHolderManager.processTicketUpdates"}) {
                            if (method.contains(key)) seen.add(key);
                        }
                    }
                    if (seen.contains("NaturalSpawner.spawnForChunk")) {
                        if (seen.contains("BiomeManager.getBiome")) seen.add("spawnBiome");
                        if (seen.contains("ServerChunkCache.getChunkFallback")) seen.add("spawnFallback");
                    }
                    for (var key : seen) counts.computeIfAbsent(key, ignored -> new int[2])[bin]++;
                }
            }
            if (!counts.containsKey("all")) throw new IllegalStateException(input);
            System.out.println(dir.getFileName());
            counts.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
                System.out.println(entry.getKey() + " " + entry.getValue()[0] + " " + entry.getValue()[1]));
        }
    }
}
