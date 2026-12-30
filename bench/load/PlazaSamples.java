import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import jdk.jfr.consumer.RecordingFile;

/** Inclusive CPU sample counts, split at five minutes. Names can overlap. */
public final class PlazaSamples {
    static final String[] KEYS = {"BiomeManager.getBiome", "Level.getNoiseBiome", "ServerLevel.optimiseRandomTick",
        "NaturalSpawner.nearestPlayer", "ServerChunkCache.getChunkFallback", "Mob.checkDespawn",
        "EntityGetter.getNearestPlayer", "PathFinder.findPath", "PathNavigation.tick", "GoalSelector.tick",
        "Zombie.tick", "ItemEntity.tick", "LivingEntity.aiStep", "ServerLevel.tickPassenger",
        "TargetingConditions.test", "NearestAttackableTargetGoal.canUse", "LookAtPlayerGoal.canUse",
        "RandomStrollGoal.canUse", "ServerEntityGetter.getNearestEntity", "PathNavigation.createPath",
        "NaturalSpawner.getRandomSpawnMobAt", "NaturalSpawner.isRightDistanceToPlayerAndSpawnPoint",
        "NaturalSpawner.spawnCategoryForPosition", "NaturalSpawner.mobsAt", "ChunkGenerator.getMobsAt",
        "TemptGoal.canUse", "RemoveBlockGoal.canUse", "GoalSelector.goalCanBeReplacedForAllFlags",
        "ChunkMap$TrackedEntity.updatePlayer", "RegionizedPlayerChunkLoader",
        "NaturalSpawner.spawnForChunk", "ServerLevel.tickNonPassenger", "EntityLookup", "Entity.push",
        "Mob.serverAiStep", "ServerEntity.sendChanges", "LevelTicks.sortContainersToTick",
        "ChunkMap.isChunkTracked", "Entity.collide", "ChunkHolderManager", "ServerChunkCache.tickChunks",
        "LivingEntity.pushEntities", "Connection.send", "ChunkGenerator", "ChunkMap.getPlayerViewDistance"};

    public static void main(String[] args) throws Exception {
        for (String input : args) {
            var dir = Path.of(input);
            var text = Files.readString(dir.resolve("console.txt"), StandardCharsets.ISO_8859_1);
            var start = JfrSummary.boundary(text, "START");
            var end = JfrSummary.boundary(text, "END");
            var counts = new HashMap<String, int[]>();
            var splits = new HashSet<Long>();
            int merges = 0;
            var leaves = new HashMap<String, int[]>();
            try (var file = new RecordingFile(dir.resolve("waits.jfr"))) {
                while (file.hasMoreEvents()) {
                    var e = file.readEvent();
                    if (e.getStartTime().isBefore(start) || !e.getStartTime().isBefore(end)) continue;
                    if (e.getEventType().getName().equals("blast.RegionChange")) {
                        if (e.getBoolean("split")) splits.add(e.getLong("source"));
                        else merges++;
                        continue;
                    }
                    if (!e.getEventType().getName().equals("jdk.ExecutionSample") || e.getStackTrace() == null) continue;
                    int bin = Duration.between(start, e.getStartTime()).getSeconds() < 300 ? 0 : 1;
                    var frames = e.getStackTrace().getFrames();
                    if (frames.isEmpty()) continue;
                    leaves.computeIfAbsent(JfrSummary.method(frames.getFirst()), k -> new int[2])[bin]++;
                    var seen = new HashSet<String>();
                    seen.add("all");
                    for (var frame : frames) {
                        String method = JfrSummary.method(frame);
                        for (String key : KEYS) if (method.contains(key)) seen.add(key);
                    }
                    for (String key : seen) counts.computeIfAbsent(key, k -> new int[2])[bin]++;
                }
            }
            if (!counts.containsKey("all")) throw new IllegalStateException(input);
            System.out.println(dir.getFileName());
            System.out.println("region_changes " + merges + " " + splits.size());
            counts.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
                System.out.println(entry.getKey() + " " + entry.getValue()[0] + " " + entry.getValue()[1]));
            leaves.entrySet().stream().sorted((a,b) -> Integer.compare(b.getValue()[1],a.getValue()[1])).limit(15)
                .forEach(e -> System.out.println("leaf " + e.getKey() + " " + e.getValue()[0] + " " + e.getValue()[1]));
        }
    }
}
