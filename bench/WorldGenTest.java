import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.Bootstrap;

/**
 * 플레이어 없이 청크를 강제로 생성해 생성 속도를 재고, 저장된 월드를 블록 단위로 비교한다.
 *
 * <pre>
 * gen     라벨 폴더 jar [청크 반지름] [JVM 옵션...]   새 월드를 만들고 걸린 시간을 출력한다
 * compare 폴더A 폴더B                                두 월드의 블록과 생물 군계를 비교한다
 * </pre>
 */
public final class WorldGenTest {
    static final int COMMAND_LIMIT = 16; // forceload 는 한 번에 256청크까지 받는다
    static final Pattern LOADED = Pattern.compile("\\] ([LM])(\\d+)$");

    static Process server;
    static OutputStream console;
    static final BitSet loaded = new BitSet();
    static final AtomicInteger marker = new AtomicInteger();

    public static void main(String[] args) throws Exception {
        if (args[0].equals("gen")) {
            generate(args[1], Path.of(args[2]).toAbsolutePath(), Path.of(args[3]).toAbsolutePath(),
                args.length > 4 ? Integer.parseInt(args[4]) : 32, args.length > 5 ? List.of(args).subList(5, args.length) : List.of());
        } else {
            System.exit(compare(Path.of(args[1]), Path.of(args[2])) ? 0 : 2);
        }
        System.exit(0);
    }

    static void command(String text) throws IOException {
        console.write((text + "\n").getBytes(StandardCharsets.UTF_8));
    }

    static void generate(String label, Path dir, Path jar, int radius, List<String> jvm) throws Exception {
        Files.createDirectories(dir);
        for (String world : List.of("world", "world_nether", "world_the_end")) {
            Path root = dir.resolve(world);
            if (Files.exists(root)) {
                try (var walk = Files.walk(root)) {
                    for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
                }
            }
        }
        if (!Files.exists(dir.resolve("eula.txt"))) throw new IllegalStateException(dir + " 에 동의한 eula.txt 가 필요합니다");
        Files.writeString(dir.resolve("server.properties"), String.join("\n", "online-mode=false", "server-ip=127.0.0.1", "server-port=" + Integer.getInteger("port", 25598),
            "level-seed=20261222", "view-distance=10", "simulation-distance=10", "pause-when-empty-seconds=-1", "max-tick-time=-1", ""));

        List<String> cmd = new ArrayList<>(List.of(ProcessHandle.current().info().command().orElse("java"), "-Xms1G", "-Xmx8G"));
        cmd.addAll(jvm);
        cmd.addAll(List.of("-jar", jar.toString(), "nogui"));
        server = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true).start();
        Runtime.getRuntime().addShutdownHook(new Thread(server::destroyForcibly));
        console = server.getOutputStream();
        CountDownLatch ready = new CountDownLatch(1);
        Thread.ofPlatform().daemon().start(() -> {
            try (var reader = new BufferedReader(new InputStreamReader(server.getInputStream(), StandardCharsets.UTF_8));
                 var log = Files.newBufferedWriter(dir.resolve("worldgen.log"))) {
                for (String line; (line = reader.readLine()) != null; ) {
                    Matcher m = LOADED.matcher(line);
                    if (m.find()) {
                        int value = Integer.parseInt(m.group(2));
                        if (m.group(1).equals("M")) marker.set(value);
                        else synchronized (loaded) { loaded.set(value); }
                        continue;
                    }
                    log.write(line);
                    log.newLine();
                    log.flush();
                    if (line.contains("Done (")) ready.countDown();
                }
            } catch (IOException ignored) {
            } finally {
                ready.countDown();
            }
        });
        if (!ready.await(4, TimeUnit.MINUTES) || !server.isAlive()) throw new IllegalStateException("서버가 시작되지 않았습니다");

        // 생성 결과만 비교하도록 물 흐름과 무작위 틱을 멈춘다.
        command("tick freeze");
        command("gamerule random_tick_speed 0");
        command("gamerule spawn_mobs false");
        console.flush();
        Thread.sleep(2000);
        long cpu0 = server.info().totalCpuDuration().orElseThrow().toNanos();
        double seconds = load("overworld", radius);
        double cpu = (server.info().totalCpuDuration().orElseThrow().toNanos() - cpu0) / 1e9;
        load("the_nether", 8);
        load("the_end", 8);
        int count = 4 * radius * radius;
        System.out.printf(Locale.ROOT, "{\"label\":\"%s\",\"chunks\":%d,\"seconds\":%.2f,\"chunks_per_s\":%.1f,\"cpu_s_per_100_chunks\":%.2f}%n",
            label, count, seconds, count / seconds, cpu * 100 / count);
        command("save-all flush");
        command("stop");
        console.flush();
        if (!server.waitFor(120, TimeUnit.SECONDS)) throw new IllegalStateException("서버가 2분 안에 종료되지 않았습니다");
    }

    static double load(String dimension, int radius) throws Exception {
        synchronized (loaded) { loaded.clear(); }
        long start = System.nanoTime();
        for (int x = -radius; x < radius; x += COMMAND_LIMIT) {
            for (int z = -radius; z < radius; z += COMMAND_LIMIT) {
                command(String.format("execute in minecraft:%s run forceload add %d %d %d %d", dimension, x * 16, z * 16,
                    Math.min(x + COMMAND_LIMIT, radius) * 16 - 1, Math.min(z + COMMAND_LIMIT, radius) * 16 - 1));
            }
        }
        console.flush();
        int side = 2 * radius, total = side * side, next = 0;
        while (next < total) {
            int round = marker.get() + 1;
            for (int i = next; i < Math.min(total, next + 512); i++) {
                command(String.format("execute in minecraft:%s if loaded %d 0 %d run say L%d", dimension, (i % side - radius) * 16, (i / side - radius) * 16, i));
            }
            command("say M" + round);
            console.flush();
            while (marker.get() < round) {
                if (!server.isAlive()) throw new IllegalStateException("서버가 종료되었습니다");
                if (System.nanoTime() - start > 300_000_000_000L) throw new IllegalStateException(dimension + ": 5분 안에 끝나지 않음, " + next + "/" + total);
                Thread.sleep(2);
            }
            synchronized (loaded) { next = loaded.nextClearBit(next); }
        }
        return (System.nanoTime() - start) / 1e9;
    }

    // ------------------------------------------------------------------ 비교

    /** 월드 폴더 안의 차원별 region 폴더. 서버마다 폴더 구조가 다르므로 이름으로 찾는다. */
    static Map<String, Path> regions(Path dir) throws IOException {
        Map<String, Path> ret = new TreeMap<>();
        try (var walk = Files.walk(dir)) {
            for (Path p : walk.filter(p -> p.getFileName().toString().equals("region") && Files.isDirectory(p)).toList()) {
                String text = dir.relativize(p).toString().toLowerCase(Locale.ROOT);
                String name = text.contains("nether") || text.contains("dim-1") ? "the_nether" : text.contains("end") || text.contains("dim1") ? "the_end" : "overworld";
                ret.put(name, p);
            }
        }
        return ret;
    }

    static CompoundTag read(byte[] region, int index) throws IOException {
        int location = ((region[index * 4] & 255) << 16) | ((region[index * 4 + 1] & 255) << 8) | (region[index * 4 + 2] & 255);
        if (location == 0) return null;
        int at = location * 4096;
        int length = ((region[at] & 255) << 24) | ((region[at + 1] & 255) << 16) | ((region[at + 2] & 255) << 8) | (region[at + 3] & 255);
        var raw = new java.io.ByteArrayInputStream(region, at + 5, length - 1);
        var in = switch (region[at + 4]) {
            case 1 -> new java.util.zip.GZIPInputStream(raw);
            case 2 -> new java.util.zip.InflaterInputStream(raw);
            case 3 -> raw;
            default -> throw new IOException("지원하지 않는 압축 방식 " + region[at + 4]);
        };
        try (var data = new java.io.DataInputStream(new java.io.BufferedInputStream(in))) {
            return NbtIo.read(data);
        }
    }

    static String[] decode(CompoundTag container, int size, int minBits) {
        String[] ret = new String[size];
        ListTag palette = container.getListOrEmpty("palette");
        long[] data = container.getLongArray("data").orElse(new long[0]);
        if (data.length == 0) {
            Arrays.fill(ret, palette.get(0).toString());
            return ret;
        }
        String[] names = new String[palette.size()];
        for (int i = 0; i < names.length; i++) names[i] = palette.get(i).toString();
        int bits = Math.max(minBits, 32 - Integer.numberOfLeadingZeros(names.length - 1)), perLong = 64 / bits;
        for (int i = 0; i < size; i++) ret[i] = names[(int) (data[i / perLong] >>> (i % perLong * bits) & (1L << bits) - 1)];
        return ret;
    }

    static boolean compare(Path a, Path b) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        Map<String, Path> left = regions(a), right = regions(b);
        if (left.isEmpty() || !left.keySet().equals(right.keySet())) throw new IllegalStateException("차원 구성이 다릅니다: " + left + " / " + right);
        boolean same = true;
        for (String dimension : left.keySet()) {
            long blocks = 0, blockDiff = 0, biomeDiff = 0;
            int chunks = 0, chunkDiff = 0, missing = 0;
            List<String> examples = new ArrayList<>();
            Map<String, Integer> kinds = new TreeMap<>();
            try (var files = Files.list(left.get(dimension))) {
                for (Path file : files.filter(f -> f.toString().endsWith(".mca") && f.toFile().length() > 8192).toList()) {
                    Path other = right.get(dimension).resolve(file.getFileName());
                    byte[] x = Files.readAllBytes(file), y = Files.exists(other) ? Files.readAllBytes(other) : new byte[8192];
                    for (int i = 0; i < 1024; i++) {
                        CompoundTag p = read(x, i);
                        if (p == null || !p.getStringOr("Status", "").endsWith("full")) continue;
                        CompoundTag q = read(y, i);
                        if (q == null || !q.getStringOr("Status", "").endsWith("full")) { missing++; continue; }
                        chunks++;
                        Map<Integer, CompoundTag> sections = new TreeMap<>();
                        q.getListOrEmpty("sections").compoundStream().forEach(s -> sections.put(s.getIntOr("Y", 0), s));
                        boolean differs = false;
                        for (CompoundTag s : p.getListOrEmpty("sections").compoundStream().toList()) {
                            CompoundTag states = s.getCompoundOrEmpty("block_states");
                            if (states.isEmpty()) continue;
                            int sy = s.getIntOr("Y", 0);
                            CompoundTag t = sections.get(sy);
                            if (t == null) { differs = true; blockDiff += 4096; continue; }
                            String[] u = decode(states, 4096, 4), v = decode(t.getCompoundOrEmpty("block_states"), 4096, 4);
                            blocks += 4096;
                            for (int k = 0; k < 4096; k++) {
                                if (u[k].equals(v[k])) continue;
                                differs = true;
                                blockDiff++;
                                kinds.merge(u[k] + " -> " + v[k], 1, Integer::sum);
                                if (examples.size() < 5) {
                                    examples.add((p.getIntOr("xPos", 0) * 16 + (k & 15)) + " " + (sy * 16 + (k >> 8)) + " " + (p.getIntOr("zPos", 0) * 16 + (k >> 4 & 15)) + ": " + u[k] + " / " + v[k]);
                                }
                            }
                            String[] m = decode(s.getCompoundOrEmpty("biomes"), 64, 1), n = decode(t.getCompoundOrEmpty("biomes"), 64, 1);
                            for (int k = 0; k < 64; k++) {
                                if (m[k].equals(n[k])) continue;
                                differs = true;
                                biomeDiff++;
                                kinds.merge("생물 군계 y=" + (sy * 16) + " " + m[k] + " -> " + n[k], 1, Integer::sum);
                            }
                        }
                        if (differs) chunkDiff++;
                    }
                }
            }
            same &= blockDiff == 0 && biomeDiff == 0 && chunks > 0;
            System.out.printf("%s: 청크 %d개 비교(한쪽에만 있음 %d), 다른 청크 %d, 다른 블록 %d/%d, 다른 생물 군계 %d%n",
                dimension, chunks, missing, chunkDiff, blockDiff, blocks, biomeDiff);
            examples.forEach(e -> System.out.println("  " + e));
            kinds.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(Integer.getInteger("kinds", 5)).forEach(e -> System.out.println("  " + e.getValue() + "x " + e.getKey()));
        }
        return same;
    }
}
