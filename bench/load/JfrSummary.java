import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordingFile;

/** Summarise server samples inside BlastBench's measurement window, excluding launch and shutdown. */
public final class JfrSummary {
    static Instant boundary(String lines, String name) {
        var match = Pattern.compile("MEASURE " + name + " (\\S+)").matcher(lines);
        if (!match.find()) throw new IllegalArgumentException(name);
        return Instant.parse(match.group(1));
    }

    static String method(RecordedFrame frame) {
        return frame.getMethod().getType().getName() + "." + frame.getMethod().getName();
    }

    static boolean storage(String m) {
        return m.contains("RegionFile") || m.contains("ChunkLoadTask") || m.contains("ChunkDataLoad")
            || m.contains("SerializableChunkData") || m.contains("ChunkSerializer") || m.contains("ChunkStorage.");
    }

    // Nearest matching frame wins. Categories are exclusive sample counts, not elapsed time.
    static String classify(List<RecordedFrame> frames) {
        for (var frame : frames) {
            String m = method(frame);
            if (m.contains(".world.level.levelgen.") || m.contains("ChunkGenerator.")
                    || m.contains("ChunkProgressionTask") && m.contains("generate")
                    || m.contains("ChunkStatusTasks.generate")) return "generation";
            if (m.contains(".world.entity.") || m.contains(".world.level.block.entity.")
                    || m.contains("EntityLookup.") || m.contains("EntityTickList.")
                    || m.contains("ServerLevel.tickNonPassenger")) return "entity";
            if (storage(m)) return "storage";
            if (m.contains("ChunkPacket") || m.contains("ChunkSender") || m.contains(".network.")
                    || m.startsWith("io.netty.") || m.contains("PacketEncoder")) return "network";
            if (m.contains("ThreadedRegionizer.") || m.contains("RegionizedData.")
                    || m.contains("RegionizedWorldData.") || m.contains("CompatGate.")) return "region";
            if (m.contains("ChunkHolder") || m.contains("ChunkMap.") || m.contains("ChunkTaskScheduler.")
                    || m.contains("ServerChunkCache.") || m.contains("ChunkLoader.")) return "chunks";
        }
        return "other";
    }

    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]);
        String console = new String(Files.readAllBytes(dir.resolve("console.txt")), java.nio.charset.StandardCharsets.ISO_8859_1);
        Instant start = boundary(console, "START"), end = boundary(console, "END");
        long[] pauses = new long[(int) Duration.between(start, end).toSeconds() / 5 + 1];
        var groups = new HashMap<String, Long>();
        var leaves = new HashMap<String, Long>();
        var allocation = new HashMap<String, Long>();
        var storageSites = new HashMap<String, Long>();
        try (var recording = new RecordingFile(dir.resolve(args.length > 1 ? args[1] : "server.jfr"))) {
            while (recording.hasMoreEvents()) {
                var event = recording.readEvent();
                if (event.getStartTime().isBefore(start) || !event.getStartTime().isBefore(end)) continue;
                String type = event.getEventType().getName();
                if (type.equals("jdk.GCPhasePause")) {
                    int bin = (int) Duration.between(start, event.getStartTime()).toSeconds() / 5;
                    pauses[bin] += event.getDuration().toNanos();
                }
                if (!type.equals("jdk.ExecutionSample") && !type.equals("jdk.ObjectAllocationSample")) continue;
                var stack = event.getStackTrace();
                if (stack == null || stack.getFrames().isEmpty()) continue;
                var frames = stack.getFrames();
                String group = classify(frames);
                if (type.equals("jdk.ExecutionSample")) {
                    groups.merge(group, 1L, Long::sum);
                    leaves.merge(method(frames.getFirst()), 1L, Long::sum);
                } else {
                    long weight = event.getLong("weight");
                    allocation.merge(group, weight, Long::sum);
                    if (group.equals("storage")) {
                        String site = frames.stream().map(JfrSummary::method).filter(JfrSummary::storage).findFirst().orElseThrow();
                        storageSites.merge(site + " " + event.getClass("objectClass").getName(), weight, Long::sum);
                    }
                }
            }
        }
        if (groups.isEmpty()) throw new IllegalStateException("No samples");
        System.out.println("samples " + groups);
        System.out.println("allocationWeights " + allocation);
        System.out.println("gcPauseMsBy5s " + java.util.Arrays.toString(
            java.util.Arrays.stream(pauses).map(nanos -> Math.round(nanos / 1e6)).toArray()));
        storageSites.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(4)
            .forEach(e -> System.out.println("storageWeight " + e.getValue() + " " + e.getKey()));
        leaves.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(10)
            .forEach(e -> System.out.println(e.getValue() + " " + e.getKey()));
    }
}
