import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import jdk.jfr.consumer.RecordingFile;

/** Player-ticket waits fully contained in the measured window. */
public final class ChunkWaitSummary {
    static double percentile(List<Long> values, double fraction) {
        return values.get((int)Math.ceil(values.size() * fraction) - 1) / 1e6;
    }

    public static void main(String[] args) throws Exception {
        for (String arg : args) {
            var dir = Path.of(arg);
            var lines = Files.readString(dir.resolve("console.txt"), StandardCharsets.ISO_8859_1);
            var start = JfrSummary.boundary(lines, "START");
            var end = JfrSummary.boundary(lines, "END");
            var groups = new TreeMap<String, List<Long>>();
            try (var file = new RecordingFile(dir.resolve("waits.jfr"));
                 var changes = Files.newBufferedWriter(dir.resolve("changes.csv"))) {
                changes.write("time_ms,action,source,target\n");
                while (file.hasMoreEvents()) {
                    var event = file.readEvent();
                    if (event.getStartTime().isBefore(start) || event.getEndTime().isAfter(end)) continue;
                    if (event.getEventType().getName().equals("blast.RegionChange")) {
                        changes.write(java.time.Duration.between(start, event.getStartTime()).toMillis() + ","
                            + (event.getBoolean("split") ? "split" : "merge") + ","
                            + event.getLong("source") + "," + event.getLong("target") + "\n");
                        continue;
                    }
                    if (!event.getEventType().getName().equals("blast.ChunkWait")) continue;
                    String phase = event.getString("phase");
                    long region = event.getLong("region");
                    long nanos = event.getDuration().toNanos();
                    groups.computeIfAbsent(phase + "," + region, k -> new ArrayList<>()).add(nanos);
                    groups.computeIfAbsent(phase + ",all", k -> new ArrayList<>()).add(nanos);
                    if (event.hasField("paced") && event.getBoolean("paced")) {
                        groups.computeIfAbsent("paced," + region, k -> new ArrayList<>()).add(nanos);
                        groups.computeIfAbsent("paced,all", k -> new ArrayList<>()).add(nanos);
                    }
                }
            }
            if (groups.isEmpty()) throw new IllegalStateException("No chunk waits in " + dir);
            try (var writer = Files.newBufferedWriter(dir.resolve("waits.csv"))) {
                writer.write("phase,region,count,p50_ms,p95_ms,max_ms\n");
                for (var entry : groups.entrySet()) {
                    var values = entry.getValue();
                    Collections.sort(values);
                    writer.write(String.format(Locale.ROOT, "%s,%d,%.3f,%.3f,%.3f%n", entry.getKey(), values.size(),
                        percentile(values, .5), percentile(values, .95), percentile(values, 1)));
                }
            }
        }
    }
}
