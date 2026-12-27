import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import jdk.jfr.consumer.RecordingFile;

/** Time relative to the driver's measurement start, in nanoseconds. */
public final class GlobalSummary {
    public static void main(String[] args) throws Exception {
        for (String arg : args) {
            var dir = Path.of(arg);
            var lines = Files.readString(dir.resolve("console.txt"), StandardCharsets.ISO_8859_1);
            var start = JfrSummary.boundary(lines, "START");
            var end = JfrSummary.boundary(lines, "END");
            int count = 0;
            try (var file = new RecordingFile(dir.resolve("waits.jfr"));
                 var ticks = Files.newBufferedWriter(dir.resolve("global.csv"));
                 var gc = Files.newBufferedWriter(dir.resolve("pauses.csv"))) {
                ticks.write("end,late,work,intermediate,periods\n");
                gc.write("start,end\n");
                while (file.hasMoreEvents()) {
                    var event = file.readEvent();
                    if (event.getEndTime().isBefore(start) || !event.getStartTime().isBefore(end)) continue;
                    long offset = Duration.between(start, event.getStartTime()).toNanos();
                    switch (event.getEventType().getName()) {
                        case "blast.GlobalTick" -> {
                            ticks.write(offset + "," + event.getLong("lateNanos") + "," + event.getLong("workNanos")
                                + "," + event.getLong("intermediateNanos") + "," + event.getLong("periods") + "\n");
                            ++count;
                        }
                        case "jdk.GCPhasePause" -> gc.write(offset + "," + Duration.between(start, event.getEndTime()).toNanos() + "\n");
                    }
                }
            }
            if (count == 0) throw new IllegalStateException("No global ticks in " + dir);
        }
    }
}
