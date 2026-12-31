import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;
import net.minecraft.SharedConstants;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.protocol.configuration.ConfigurationProtocols;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerAbilitiesPacket;
import net.minecraft.network.protocol.login.LoginProtocols;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.phys.Vec3;

/**
 * 봇을 접속시켜 서버의 틱 속도와 청크 처리량을 측정한다.
 *
 * <p>실행 방법은 bench/README.md 를 참고한다. 바닐라 서버 jar 의 패킷 코덱을 그대로 사용하므로
 * 클래스패스에 바닐라 서버와 라이브러리가 있어야 한다.
 */
public final class BlastBench {
    static final int VIEW = Integer.getInteger("blast.bench.view", 10);
    static final int FLY_Y = 200;

    static final Map<String, Integer> LOGIN_IN = new HashMap<>(), LOGIN_OUT = new HashMap<>();
    static final Map<String, Integer> CONFIG_IN = new HashMap<>(), CONFIG_OUT = new HashMap<>();
    static final Map<String, Integer> PLAY_IN = new HashMap<>(), PLAY_OUT = new HashMap<>();

    static void ids(ProtocolInfo.DetailsProvider provider, Map<String, Integer> out) {
        provider.details().listPackets((type, id) -> out.put(type.id().getPath(), id));
    }

    // ------------------------------------------------------------------ 봇

    static class Bot implements Runnable {
        final int index;
        final String name;
        final int port;
        final CountDownLatch joined;
        volatile boolean inPlay, closed, stopping;
        volatile String closeReason = "";
        volatile double x, y, z;
        volatile double velX, velZ;
        final Set<Long> loaded = java.util.concurrent.ConcurrentHashMap.newKeySet();
        final AtomicLong chunks = new AtomicLong();
        final AtomicLong bytes = new AtomicLong();
        final AtomicLong sentBytes = new AtomicLong();
        final AtomicLong playEntries = new AtomicLong();
        final AtomicLong corrections = new AtomicLong();
        volatile boolean climbs;
        volatile int climbTicks;
        final AtomicLong deaths = new AtomicLong();
        long lastGameTime = Long.MIN_VALUE, lastTimeArrival;
        final List<long[]> timePackets = java.util.Collections.synchronizedList(new ArrayList<>());
        double fillSum, footSum;
        int samples;
        int missing, longest, gaps, incomplete, worstView;

        private Socket socket;
        private OutputStream out;
        private int threshold = -1;
        volatile boolean reconnect;
        private volatile boolean draining;
        volatile boolean drained;
        volatile int sequence;
        private final Object writeLock = new Object();

        Bot(int index, int port, CountDownLatch joined) {
            this.index = index;
            this.name = String.format(Locale.ROOT, "Bot%02d", index);
            this.port = port;
            this.joined = joined;
        }

        @Override
        public void run() {
            do {
                this.reconnect = false;
                this.connect();
                if (this.reconnect) {
                    if (this.draining && !this.drained) {
                        System.err.println("Bot shutdown failed during reconnect: " + this.name);
                        return;
                    }
                    this.draining = false;
                    this.drained = false;
                    this.loaded.clear();
                    this.threshold = -1;
                    this.inPlay = false;
                    this.closed = false;
                    this.closeReason = "";
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            } while (this.reconnect && !this.stopping);
        }

        private void connect() {
            boolean eof = false;
            try {
                this.socket = new Socket();
                this.socket.setTcpNoDelay(true);
                this.socket.setReceiveBufferSize(1 << 20);
                this.socket.connect(new InetSocketAddress("127.0.0.1", this.port), 10_000);
                this.out = this.socket.getOutputStream();
                DataInputStream in = new DataInputStream(new BufferedInputStream(this.socket.getInputStream(), 1 << 18));
                this.login(in);
                while (this.configuration(in)) {
                    this.play(in);
                }
            } catch (Throwable t) {
                if (this.draining && t instanceof EOFException) {
                    eof = true;
                } else if (this.draining || (!this.stopping && !this.reconnect)) {
                    if (this.closeReason.isEmpty()) this.closeReason = t.toString();
                }
            } finally {
                this.close();
                this.drained = eof;
                this.closed = true;
            }
        }

        // Stop writes before sending FIN. The reader stays alive until the peer closes.
        void finishSending() throws IOException {
            synchronized (this.writeLock) {
                if (!this.inPlay || this.closed || this.draining) throw new IOException("Bot is not in play: " + this.name);
                this.draining = true;
                this.socket.shutdownOutput();
            }
        }

        void reconnectForTest() throws IOException {
            String mode = System.getProperty("blast.bench.disconnect", "close");
            System.out.println("CUT " + this.name + " " + mode + " " + Instant.now());
            if (Boolean.getBoolean("blast.bench.traceDisconnect")) {
                System.out.println("BENCH_CUT " + this.socket.getLocalPort() + " " + Instant.now());
            }
            this.reconnect = true;
            switch (mode) {
                case "close" -> this.close();
                case "fin" -> this.finishSending();
                case "reset" -> {
                    this.socket.setSoLinger(true, 0);
                    this.close();
                }
                default -> throw new IllegalArgumentException(mode);
            }
        }

        void close() {
            try {
                if (this.socket != null) this.socket.close();
            } catch (IOException ignored) {
            }
        }

        private void login(DataInputStream in) throws Exception {
            this.send(0, b -> {
                b.writeVarInt(SharedConstants.getCurrentVersion().protocolVersion());
                b.writeUtf("127.0.0.1");
                b.writeShort(this.port);
                b.writeVarInt(2);
            });
            this.send(LOGIN_OUT.get("hello"), b -> {
                b.writeUtf(this.name);
                b.writeUUID(UUID.nameUUIDFromBytes(("OfflinePlayer:" + this.name).getBytes(StandardCharsets.UTF_8)));
            });
            int compression = LOGIN_IN.get("login_compression"), finished = LOGIN_IN.get("login_finished");
            int disconnect = LOGIN_IN.get("login_disconnect"), query = LOGIN_IN.get("custom_query");
            while (true) {
                FriendlyByteBuf p = this.read(in);
                int id = p.readVarInt();
                if (id == compression) {
                    this.threshold = p.readVarInt();
                } else if (id == query) {
                    int transaction = p.readVarInt();
                    this.send(LOGIN_OUT.get("custom_query_answer"), b -> {
                        b.writeVarInt(transaction);
                        b.writeBoolean(false);
                    });
                } else if (id == disconnect) {
                    throw this.kicked(p);
                } else if (id == finished) {
                    this.send(LOGIN_OUT.get("login_acknowledged"), b -> { });
                    return;
                }
            }
        }

        boolean enterPlay() throws InterruptedException { return true; }

        private boolean configuration(DataInputStream in) throws Exception {
            this.send(CONFIG_OUT.get("client_information"), b -> new ClientInformation(
                "ko_kr", VIEW, net.minecraft.world.entity.player.ChatVisiblity.FULL, true, 0,
                net.minecraft.world.entity.HumanoidArm.RIGHT, false, true,
                net.minecraft.server.level.ParticleStatus.ALL).write(b));
            int packs = CONFIG_IN.get("select_known_packs"), keepAlive = CONFIG_IN.get("keep_alive");
            int ping = CONFIG_IN.get("ping"), disconnect = CONFIG_IN.get("disconnect"), finish = CONFIG_IN.get("finish_configuration");
            while (true) {
                FriendlyByteBuf p = this.read(in);
                int id = p.readVarInt();
                if (id == packs) {
                    this.send(CONFIG_OUT.get("select_known_packs"), b -> b.writeVarInt(0));
                } else if (id == keepAlive) {
                    long key = p.readLong();
                    this.send(CONFIG_OUT.get("keep_alive"), b -> b.writeLong(key));
                } else if (id == ping) {
                    int key = p.readInt();
                    this.send(CONFIG_OUT.get("pong"), b -> b.writeInt(key));
                } else if (id == disconnect) {
                    throw this.kicked(p);
                } else if (id == finish) {
                    this.send(CONFIG_OUT.get("finish_configuration"), b -> { });
                    return this.enterPlay();
                }
            }
        }

        private void play(DataInputStream in) throws Exception {
            int chunk = PLAY_IN.get("level_chunk_with_light"), forget = PLAY_IN.get("forget_level_chunk");
            int batch = PLAY_IN.get("chunk_batch_finished"), position = PLAY_IN.get("player_position");
            int time = PLAY_IN.get("set_time"), keepAlive = PLAY_IN.get("keep_alive"), ping = PLAY_IN.get("ping");
            int disconnect = PLAY_IN.get("disconnect"), restart = PLAY_IN.get("start_configuration");
            int respawn = PLAY_IN.get("respawn"), killed = PLAY_IN.get("player_combat_kill");
            while (true) {
                FriendlyByteBuf p = this.read(in);
                int id = p.readVarInt();
                if (this.needsWholePackets()) this.received(id, new FriendlyByteBuf(p.duplicate()));
                if (id == chunk) {
                    this.loaded.add(key(p.readInt(), p.readInt()));
                    this.chunks.incrementAndGet();
                } else if (id == forget) {
                    long packed = p.readLong();
                    this.loaded.remove(key((int) packed, (int) (packed >> 32)));
                } else if (id == batch) {
                    this.send(PLAY_OUT.get("chunk_batch_received"), b -> b.writeFloat(64.0F));
                } else if (id == time) {
                    // 서버에 따라 20틱마다가 아니라 매 틱 보내기도 하므로 게임 시간이 20틱 이상 지난 것만 센다.
                    // Folia 는 region 이 20틱을 진행할 때마다 보내고 게임 시간은 전역으로 흐르므로,
                    // 게임 시간이 덜 지났더라도 패킷이 드문드문 오면 그대로 센다.
                    long gameTime = p.readLong(), now = System.nanoTime();
                    boolean sparse = now - this.lastTimeArrival >= 400_000_000L;
                    this.lastTimeArrival = now;
                    if (this.lastGameTime == Long.MIN_VALUE || gameTime < this.lastGameTime || gameTime - this.lastGameTime >= 19 || sparse) {
                        this.lastGameTime = gameTime;
                        this.timePackets.add(new long[] {now, gameTime});
                    }
                } else if (id == position) {
                    this.teleported(ClientboundPlayerPositionPacket.STREAM_CODEC.decode(p));
                } else if (id == keepAlive) {
                    long key = p.readLong();
                    this.send(PLAY_OUT.get("keep_alive"), b -> b.writeLong(key));
                } else if (id == ping) {
                    int key = p.readInt();
                    this.send(PLAY_OUT.get("pong"), b -> b.writeInt(key));
                } else if (id == respawn) {
                    this.loaded.clear();
                    this.send(PLAY_OUT.get("player_loaded"), b -> { });
                } else if (id == killed) {
                    this.deaths.incrementAndGet();
                    this.send(PLAY_OUT.get("client_command"), b -> b.writeVarInt(0)); // 리스폰
                } else if (id == disconnect) {
                    throw this.kicked(p);
                } else if (id == restart) {
                    this.inPlay = false;
                    this.send(PLAY_OUT.get("configuration_acknowledged"), b -> { });
                    return;
                }
            }
        }

        private void teleported(ClientboundPlayerPositionPacket packet) throws IOException {
            Vec3 pos = packet.change().position();
            this.x = pos.x;
            this.y = pos.y;
            this.z = pos.z;
            this.corrections.incrementAndGet();
            this.climbTicks = 40;
            this.send(PLAY_OUT.get("accept_teleportation"), b -> ServerboundAcceptTeleportationPacket.STREAM_CODEC.encode(b,
                new ServerboundAcceptTeleportationPacket(packet.id(), pos.x, pos.y, pos.z, packet.change().yRot(), packet.change().xRot())));
            if (!this.inPlay) {
                this.send(PLAY_OUT.get("player_loaded"), b -> { });
                Abilities abilities = new Abilities();
                abilities.flying = true;
                abilities.mayfly = true;
                this.send(PLAY_OUT.get("player_abilities"), b -> ServerboundPlayerAbilitiesPacket.STREAM_CODEC.encode(b, new ServerboundPlayerAbilitiesPacket(abilities)));
                this.inPlay = true;
                if (this.playEntries.incrementAndGet() > 1)
                    System.out.println("BACK " + this.name + " " + Instant.now());
                this.joined.countDown();
            }
        }

        /** 클라이언트 틱마다 한 번 호출한다. */
        void tick() {
            if (!this.inPlay || this.closed) return;
            try {
                boolean climbing = false;
                if (this.climbs && Math.abs(this.y - FLY_Y) < 6) { // 막히면 장애물 위로 올라가서 지나간 뒤 내려온다.
                    double height = this.climbTicks > 0 ? FLY_Y + 4 : FLY_Y;
                    if (this.climbTicks > 0) this.climbTicks--;
                    climbing = height - this.y > 0.5;
                    this.y += Math.clamp(height - this.y, -0.5, 0.5);
                }
                if (!climbing) {
                    this.x += this.velX / 20.0;
                    this.z += this.velZ / 20.0;
                }
                this.send(PLAY_OUT.get("move_player_pos"), b -> ServerboundMovePlayerPacket.Pos.STREAM_CODEC.encode(b,
                    new ServerboundMovePlayerPacket.Pos(this.x, this.y, this.z, false, false)));
                this.send(PLAY_OUT.get("client_tick_end"), b -> { });
            } catch (IOException e) {
                this.close();
            }
        }

        /** 발밑 근처의 블록을 부수고, 들고 있는 블록을 놓고, 대화와 명령어를 보낸다. */
        void act(java.util.Random random) {
            if (!this.inPlay || this.closed) return;
            try {
                net.minecraft.core.BlockPos ground = net.minecraft.core.BlockPos.containing(this.x + random.nextInt(5) - 2, FLY_Y - 1, this.z + random.nextInt(5) - 2);
                net.minecraft.core.Direction up = net.minecraft.core.Direction.UP;
                this.send(PLAY_OUT.get("set_carried_item"), b -> b.writeShort(random.nextInt(9)));
                switch (random.nextInt(4)) {
                    case 0 -> {
                        var packet = new net.minecraft.network.protocol.game.ServerboundPlayerActionPacket(
                            net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, ground, up, ++this.sequence);
                        this.send(PLAY_OUT.get("player_action"), b -> net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.STREAM_CODEC.encode(b, packet));
                    }
                    case 1, 2 -> {
                        var hit = new net.minecraft.world.phys.BlockHitResult(Vec3.atCenterOf(ground).add(0, 0.5, 0), up, ground, false);
                        var packet = new net.minecraft.network.protocol.game.ServerboundUseItemOnPacket(net.minecraft.world.InteractionHand.MAIN_HAND, hit, ++this.sequence);
                        this.send(PLAY_OUT.get("use_item_on"), b -> net.minecraft.network.protocol.game.ServerboundUseItemOnPacket.STREAM_CODEC.encode(b, packet));
                    }
                    default -> {
                        if (random.nextInt(10) != 0) return;
                        this.send(PLAY_OUT.get("chat_command"), b -> b.writeUtf(random.nextBoolean() ? "me 이동 중" : "msg Bot00 안녕"));
                    }
                }
            } catch (IOException e) {
                this.close();
            }
        }

        void sample() {
            if (SOAK && (this.closed || !this.inPlay)) {
                missing = incomplete = 0;
                return;
            }
            if (this.closed) { // 끊긴 봇은 아무것도 보지 못한 것으로 계산
                this.samples++;
                return;
            }
            int cx = (int) Math.floor(this.x) >> 4, cz = (int) Math.floor(this.z) >> 4, have = 0, want = 0;
            for (int dx = -VIEW; dx <= VIEW; dx++) {
                for (int dz = -VIEW; dz <= VIEW; dz++) {
                    if (dx * dx + dz * dz > VIEW * VIEW) continue;
                    want++;
                    if (this.loaded.contains(key(cx + dx, cz + dz))) have++;
                }
            }
            this.fillSum += (double) have / want;
            boolean present = this.loaded.contains(key(cx, cz));
            this.footSum += present ? 1 : 0;
            if (SOAK) {
                if (!present && missing == 0) gaps++;
                missing = present ? 0 : missing + 1;
                longest = Math.max(longest, missing);
                incomplete = have == want ? 0 : incomplete + 1;
                worstView = Math.max(worstView, incomplete);
            }
            this.samples++;
        }

        private IOException kicked(FriendlyByteBuf p) {
            byte[] raw = new byte[Math.min(p.readableBytes(), 300)];
            p.readBytes(raw);
            this.closeReason = "서버가 연결을 끊음: " + new String(raw, StandardCharsets.UTF_8).replaceAll("[^\\x20-\\x7e\\uac00-\\ud7a3]", " ").trim();
            return new IOException(this.closeReason);
        }

        /** 받은 패킷을 모두 확인하는 시험용 봇이 재정의한다. */
        void received(int id, FriendlyByteBuf packet) throws IOException {
        }

        /** 패킷 전체가 필요하면 true */
        boolean needsWholePackets() {
            return false;
        }

        private FriendlyByteBuf read(DataInputStream in) throws IOException, DataFormatException {
            if (this.draining) {
                in.transferTo(OutputStream.nullOutputStream());
                throw new EOFException();
            }
            int length = readVarInt(in);
            byte[] frame = new byte[length];
            in.readFully(frame);
            this.bytes.addAndGet(length);
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(frame));
            if (this.threshold < 0) return buf;
            int size = buf.readVarInt();
            if (size == 0) return buf;
            // 필요한 값은 모두 패킷 앞부분에 있으므로 일부만 압축을 풀어 봇의 CPU 사용량을 줄인다.
            byte[] head = new byte[this.needsWholePackets() ? size : Math.min(size, 512)];
            Inflater inflater = new Inflater();
            try {
                inflater.setInput(frame, buf.readerIndex(), buf.readableBytes());
                int done = 0;
                while (done < head.length) {
                    int n = inflater.inflate(head, done, head.length - done);
                    if (n == 0 && (inflater.finished() || inflater.needsInput())) break;
                    done += n;
                }
            } finally {
                inflater.end();
            }
            return new FriendlyByteBuf(Unpooled.wrappedBuffer(head));
        }

        void send(int id, java.util.function.Consumer<FriendlyByteBuf> writer) throws IOException {
            FriendlyByteBuf body = new FriendlyByteBuf(Unpooled.buffer());
            body.writeVarInt(id);
            writer.accept(body);
            byte[] raw = new byte[body.readableBytes()];
            body.readBytes(raw);
            FriendlyByteBuf inner = new FriendlyByteBuf(Unpooled.buffer());
            if (this.threshold >= 0) {
                if (raw.length >= this.threshold) {
                    inner.writeVarInt(raw.length);
                    Deflater deflater = new Deflater();
                    deflater.setInput(raw);
                    deflater.finish();
                    ByteArrayOutputStream packed = new ByteArrayOutputStream();
                    byte[] tmp = new byte[1024];
                    while (!deflater.finished()) packed.write(tmp, 0, deflater.deflate(tmp));
                    deflater.end();
                    inner.writeBytes(packed.toByteArray());
                } else {
                    inner.writeVarInt(0);
                    inner.writeBytes(raw);
                }
            } else {
                inner.writeBytes(raw);
            }
            FriendlyByteBuf framed = new FriendlyByteBuf(Unpooled.buffer());
            framed.writeVarInt(inner.readableBytes());
            framed.writeBytes((ByteBuf) inner);
            byte[] data = new byte[framed.readableBytes()];
            framed.readBytes(data);
            synchronized (this.writeLock) {
                if (this.draining) return;
                this.out.write(data);
                this.sentBytes.addAndGet(data.length);
            }
        }

        static int readVarInt(InputStream in) throws IOException {
            int value = 0, shift = 0;
            while (true) {
                int b = in.read();
                if (b < 0) throw new EOFException("서버가 연결을 닫음");
                value |= (b & 127) << shift;
                if ((b & 128) == 0) return value;
                shift += 7;
            }
        }
    }

    static void stopBots(List<? extends Bot> bots) throws InterruptedException {
        for (Bot bot : bots) {
            bot.stopping = true;
            if (bot.closed || bot.draining) continue;
            if (!bot.inPlay) {
                bot.close();
                continue;
            }
            try {
                bot.finishSending();
            } catch (IOException ex) {
                System.err.println("Bot shutdown failed: " + bot.name + " " + ex);
                bot.close();
            }
        }
        // One deadline for the entire group, even when a server stops responding.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        for (Bot bot : bots) {
            if (!bot.draining) continue;
            while (!bot.closed && System.nanoTime() < deadline) Thread.sleep(10);
            if (!bot.closed) {
                System.err.println("Bot shutdown timeout: " + bot.name);
                bot.close();
            } else if (!bot.drained) {
                System.err.println("Bot shutdown failed: " + bot.name + " " + bot.closeReason);
            }
        }
    }

    static long key(int x, int z) {
        return ((long) z << 32) | (x & 0xFFFFFFFFL);
    }

    // ------------------------------------------------------------------ 서버 프로세스

    /** Windows 의 자식 프로세스는 부모의 CPU 선호도를 물려받으므로, 서버를 띄우는 동안만 값을 바꾼다. */
    static void affinity(long mask) throws Throwable {
        Linker linker = Linker.nativeLinker();
        SymbolLookup kernel = SymbolLookup.libraryLookup("kernel32", Arena.global());
        MemorySegment self = (MemorySegment) linker.downcallHandle(kernel.find("GetCurrentProcess").orElseThrow(),
            FunctionDescriptor.of(ValueLayout.ADDRESS)).invokeExact();
        int ok = (int) linker.downcallHandle(kernel.find("SetProcessAffinityMask").orElseThrow(),
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG)).invokeExact(self, mask);
        if (ok == 0) throw new IllegalStateException("CPU 선호도를 설정하지 못했습니다: " + Long.toHexString(mask));
    }

    static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (var walk = Files.walk(root)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
        }
    }

    static long peakMemory(long pid) throws Exception {
        Process ps = new ProcessBuilder("powershell", "-NoProfile", "-Command", "(Get-Process -Id " + pid + ").PeakWorkingSet64").start();
        String text = new String(ps.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        return text.isEmpty() ? 0 : Long.parseLong(text);
    }

    // ------------------------------------------------------------------ 측정

    record Options(String label, Path dir, Path jar, String scenario, int bots, int seconds, String cpu, String heap, int port, Path result, String endCommand, List<String> jvm) {
    }

    static Options parse(String[] args) {
        Map<String, String> m = new HashMap<>();
        List<String> jvm = new ArrayList<>();
        for (String a : args) {
            int eq = a.indexOf('=');
            if (a.startsWith("--jvm=")) jvm.add(a.substring(6));
            else if (a.startsWith("--") && eq > 0) m.put(a.substring(2, eq), a.substring(eq + 1));
            else throw new IllegalArgumentException("알 수 없는 인자: " + a);
        }
        for (String required : List.of("label", "dir", "jar", "scenario")) {
            if (!m.containsKey(required)) throw new IllegalArgumentException("--" + required + "=... 가 필요합니다");
        }
        return new Options(m.get("label"), Path.of(m.get("dir")).toAbsolutePath(), Path.of(m.get("jar")).toAbsolutePath(),
            m.get("scenario").toUpperCase(Locale.ROOT), Integer.parseInt(m.getOrDefault("bots", "60")),
            Integer.parseInt(m.getOrDefault("seconds", "60")), m.getOrDefault("cpu", "16"), m.getOrDefault("heap", "8G"),
            Integer.parseInt(m.getOrDefault("port", "25599")), Path.of(m.getOrDefault("result", "results.jsonl")).toAbsolutePath(), m.get("end-command"), jvm);
    }

    static final boolean SOAK = Boolean.getBoolean("blast.bench.soak");
    static final boolean FIXED_MOBS = Boolean.getBoolean("blast.bench.fixedMobs");
    static final boolean SHIFT_ROUTE = Boolean.getBoolean("blast.bench.shiftRoute");
    static final int ROUTE_OFFSET = SHIFT_ROUTE ? 16 : 0;
    static final boolean PLAZA = Boolean.getBoolean("blast.bench.plaza");

    static void prepare(Options o) throws IOException {
        Files.createDirectories(o.dir);
        if (Boolean.getBoolean("blast.bench.replay")) {
            if (!Files.isRegularFile(o.dir.resolve("world/level.dat"))) throw new IOException("Missing replay world");
        } else {
            for (String world : List.of("world", "world_nether", "world_the_end")) deleteTree(o.dir.resolve(world));
        }
        Files.writeString(o.dir.resolve("server.properties"), String.join("\n",
            "online-mode=false", "server-ip=127.0.0.1", "server-port=" + o.port, "level-seed=20261222",
            "view-distance=" + VIEW, "simulation-distance=" + Integer.getInteger("blast.bench.simulation", VIEW),
            "gamemode=creative", "force-gamemode=true",
            "max-players=200", "white-list=false", "enforce-whitelist=false", "spawn-protection=0", "allow-flight=true", "enforce-secure-profile=false",
            "difficulty=easy", "pause-when-empty-seconds=-1", "") );
        // 봇이 한꺼번에 접속하므로 접속 간격 제한만 해제하고 나머지는 각 서버의 기본값을 사용한다.
        if (!Files.exists(o.dir.resolve("bukkit.yml"))) {
            Files.writeString(o.dir.resolve("bukkit.yml"), "settings:\n  connection-throttle: -1\n");
        }
        if (!Files.exists(o.dir.resolve("eula.txt"))) throw new IllegalStateException(o.dir + " 에 동의한 eula.txt 가 필요합니다");
    }

    public static void main(String[] args) throws Throwable {
        Options o = parse(args);
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        ids(LoginProtocols.CLIENTBOUND_TEMPLATE, LOGIN_IN);
        ids(LoginProtocols.SERVERBOUND_TEMPLATE, LOGIN_OUT);
        ids(ConfigurationProtocols.CLIENTBOUND_TEMPLATE, CONFIG_IN);
        ids(ConfigurationProtocols.SERVERBOUND_TEMPLATE, CONFIG_OUT);
        ids(GameProtocols.CLIENTBOUND_TEMPLATE, PLAY_IN);
        ids(GameProtocols.SERVERBOUND_TEMPLATE, PLAY_OUT);
        prepare(o);

        // 9950X3D 기준: 0~15 는 첫 번째 CCD, 16~31 은 두 번째 CCD. 봇과 서버가 코어를 공유하지 않게 한다.
        long serverMask = switch (o.cpu) {
            case "4" -> 0x55L;
            case "16" -> 0xFFFFL;
            default -> Long.decode(o.cpu);
        };
        long botMask = Long.getLong("blast.bench.botMask", 0xFFFF0000L);
        if (System.getProperty("blast.bench.botMask") != null && (botMask & serverMask) != 0)
            throw new IllegalArgumentException("Overlapping CPU masks");
        List<String> command = new ArrayList<>(List.of(ProcessHandle.current().info().command().orElse("java"), "-Xms1G", "-Xmx" + o.heap));
        // JVM 이 이 프로세서 제한을 반영하지 않고 32개로 인식하므로 사용할 수 있는 수를 직접 알려 준다.
        if (serverMask != 0) command.add("-XX:ActiveProcessorCount=" + Long.bitCount(serverMask));
        command.addAll(o.jvm);
        command.addAll(List.of("-jar", o.jar.toString(), "nogui"));
        ProcessBuilder builder = new ProcessBuilder(command).directory(o.dir.toFile()).redirectErrorStream(true);
        long started = System.nanoTime();
        affinity(serverMask);
        Process server;
        try {
            server = builder.start();
        } finally {
            affinity(botMask);
        }
        Runtime.getRuntime().addShutdownHook(new Thread(server::destroyForcibly));

        CountDownLatch ready = new CountDownLatch(1);
        AtomicLong errors = new AtomicLong();
        Path log = o.dir.resolve("bench-" + o.scenario + "-" + o.cpu + ".log");
        Thread.ofPlatform().daemon().start(() -> {
            try (var reader = new BufferedReader(new InputStreamReader(server.getInputStream(), StandardCharsets.UTF_8)); var writer = Files.newBufferedWriter(log)) {
                for (String line; (line = reader.readLine()) != null; ) {
                    writer.write(line);
                    writer.newLine();
                    writer.flush();
                    if (line.contains("Done (")) ready.countDown();
                    if (line.contains("ERROR]") || line.contains("/ERROR")) errors.incrementAndGet();
                }
            } catch (IOException ignored) {
            } finally {
                ready.countDown();
            }
        });
        if (!ready.await(5, TimeUnit.MINUTES) || !server.isAlive()) {
            server.destroyForcibly();
            throw new IllegalStateException("서버가 시작되지 않았습니다. 로그: " + log);
        }
        double startSeconds = (System.nanoTime() - started) / 1e9;
        System.out.printf("[%s %s cpu=%s] 서버 시작 %.1f초%n", o.label, o.scenario, o.cpu, startSeconds);

        CountDownLatch joined = new CountDownLatch(o.bots);
        List<Bot> bots = new ArrayList<>();
        for (int i = 0; i < o.bots; i++) {
            Bot bot = new Bot(i, o.port, joined);
            bots.add(bot);
            Thread.ofVirtual().start(bot);
            Thread.sleep(100);
        }
        for (int i = 0; i < 600 && joined.getCount() > 0; i++) { // 최대 60초. 남은 봇이 모두 거부되면 바로 끝낸다.
            if (bots.stream().filter(b -> b.closed && !b.inPlay).count() >= joined.getCount()) break;
            Thread.sleep(100);
        }
        System.out.printf("  접속 %d/%d%n", o.bots - joined.getCount(), o.bots);
        for (Bot b : bots) if (b.closed) System.out.println("  " + b.name + ": " + b.closeReason);
        if (joined.getCount() == o.bots) {
            server.destroyForcibly();
            throw new IllegalStateException("접속한 봇이 없습니다. 로그: " + log);
        }

        var ticker = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().factory());
        ticker.scheduleAtFixedRate(() -> bots.forEach(Bot::tick), 0, 50, TimeUnit.MILLISECONDS);

        OutputStream console = server.getOutputStream();
        if (FIXED_MOBS) {
            // Pin the overworld clock, not the game tick counter or natural spawning.
            console.write("minecraft:gamerule advance_time false\nminecraft:time set 18000\n".getBytes(StandardCharsets.UTF_8));
            console.flush();
        }
        if (!o.scenario.equals("L") && !o.scenario.equals("S")) { // 지형에 부딪히지 않는 높이로 올린 뒤 스폰 주변 청크가 채워지기를 기다린다.
            for (Bot b : bots) {
                double a = 2 * Math.PI * b.index / o.bots;
                teleport(console, b, ROUTE_OFFSET + 8 * Math.cos(a), ROUTE_OFFSET + 8 * Math.sin(a));
            }
            Thread.sleep(15_000);
        }

        long[] chunks0 = bots.stream().mapToLong(b -> b.chunks.get()).toArray();
        long[] corrections0 = bots.stream().mapToLong(b -> b.corrections.get()).toArray();
        long rx0 = bots.stream().mapToLong(b -> b.bytes.get()).sum();
        long tx0 = bots.stream().mapToLong(b -> b.sentBytes.get()).sum();
        long driver0 = ProcessHandle.current().info().totalCpuDuration().orElseThrow().toNanos();
        long cpu0 = server.info().totalCpuDuration().orElseThrow().toNanos();
        long t0 = System.nanoTime();
        System.out.println((SOAK ? "WARMUP START " : "MEASURE START ") + Instant.now());
        int expectedTeleports = 0;
        switch (o.scenario) {
            case "I", "M" -> { }
            case "T" -> {
                double spacing = Boolean.getBoolean("blast.bench.distributed")
                    ? 16 * Integer.getInteger("blast.bench.stride", Boolean.getBoolean("blast.bench.separate") ? 80 : 40) : 12;
                for (Bot b : bots) {
                    double a = 2 * Math.PI * b.index / o.bots;
                    if (PLAZA) {
                        if (b.index < 30) teleport(console, b, 36 * Math.cos(a * 10 / 3), 36 * Math.sin(a * 10 / 3));
                        else teleport(console, b, b.index % 10 * 10 - 45, b.index / 10 * 10 - 55);
                    } else if (b.index < Integer.getInteger("blast.bench.travellers", 1) && Boolean.getBoolean("blast.bench.crossing")) {
                        int row = 1 + (o.bots * 3 + 99) / 100;
                        startCrossing(console, b, spacing, row, SHIFT_ROUTE);
                    } else if (group(b, o.bots) < 30) {
                        b.velX = 5.6 * Math.cos(a);
                        b.velZ = 5.6 * Math.sin(a);
                    } else if (group(b, o.bots) < 90) {
                        teleport(console, b, ROUTE_OFFSET + spacing * (1 + b.index % 10),
                                ROUTE_OFFSET + spacing * (1 + b.index / 10));
                    }
                }
            }
            case "R" -> { // 한곳에서 출발해 사방으로 초당 20블록씩 퍼진다.
                for (Bot b : bots) {
                    double a = 2 * Math.PI * b.index / o.bots;
                    b.velX = 20 * Math.cos(a);
                    b.velZ = 20 * Math.sin(a);
                }
            }
            case "L" -> { // 3000블록 간격의 새 지역으로 흩어진 뒤 초당 5.6블록(달리기 속도)으로 이동한다.
                expectedTeleports = 1;
                int side = (int) Math.ceil(Math.sqrt(o.bots));
                for (Bot b : bots) {
                    teleport(console, b, 3000.0 * (b.index % side + 1), 3000.0 * (b.index / side + 1));
                    b.velX = 5.6;
                }
            }
            case "S" -> { // 흩어져서 활동한다. 이동과 활동은 scatter 에서 처리한다.
                for (Bot b : bots) {
                    teleport(console, b, hubX(b), hubZ(b));
                }
                Thread.sleep(5000);
                for (Bot b : bots) {
                    buildHub(console, b);
                    b.climbs = true;
                }
            }
            default -> throw new IllegalArgumentException("시나리오는 I, R, L, M, S, T 중 하나입니다");
        }
        for (int s = 0; s < o.seconds + (SOAK ? 300 : 0) && server.isAlive(); s++) {
            if (SOAK && s == 300) {
                chunks0 = bots.stream().mapToLong(b -> b.chunks.get()).toArray();
                corrections0 = bots.stream().mapToLong(b -> b.corrections.get()).toArray();
                rx0 = bots.stream().mapToLong(b -> b.bytes.get()).sum();
                tx0 = bots.stream().mapToLong(b -> b.sentBytes.get()).sum();
                driver0 = ProcessHandle.current().info().totalCpuDuration().orElseThrow().toNanos();
                cpu0 = server.info().totalCpuDuration().orElseThrow().toNanos();
                t0 = System.nanoTime();
                System.out.println("MEASURE START " + Instant.now());
            }
            if (SOAK && !PLAZA && s > 0 && s % 60 == 0) {
                for (Bot bot : bots) if (bot.index >= 3 && group(bot, bots.size()) < 30) {
                    bot.velX *= -1;
                    bot.velZ *= -1;
                }
            }
            if (o.scenario.equals("M")) mutate(console, bots, s);
            if (o.scenario.equals("S")) scatter(console, bots, s);
            if (o.scenario.equals("T")) mix(console, bots, s);
            Thread.sleep(1000);
            if (!SOAK || s >= 300) bots.forEach(Bot::sample);
            if (o.scenario.equals("T") && s % 5 == 4) {
                console.write("loadsample\n".getBytes(StandardCharsets.UTF_8));
                console.flush();
            }
        }
        long t1 = System.nanoTime();
        System.out.println("MEASURE END " + Instant.now());
        if (SOAK) for (Bot bot : bots) {
            System.out.printf(Locale.ROOT, "GROUND %d %d %d %d %d %d %d %d%n", bot.index, bot.samples,
                bot.samples - (int)bot.footSum, bot.gaps, bot.longest, bot.missing, bot.worstView, bot.incomplete);
        }
        double seconds = (t1 - t0) / 1e9;
        double driverCpu = (ProcessHandle.current().info().totalCpuDuration().orElseThrow().toNanos() - driver0) / 1e7 / seconds;
        long rx = bots.stream().mapToLong(b -> b.bytes.get()).sum() - rx0;
        long tx = bots.stream().mapToLong(b -> b.sentBytes.get()).sum() - tx0;
        long entries = bots.stream().mapToLong(b -> b.playEntries.get()).sum();
        long playing = bots.stream().filter(b -> b.inPlay && !b.closed).count();
        boolean alive = server.isAlive();
        double cpu = alive ? (server.info().totalCpuDuration().orElseThrow().toNanos() - cpu0) / 1e7 / seconds : Double.NaN;
        long memory = alive ? peakMemory(server.pid()) : 0;

        long chunks = 0, corrections = 0;
        double fill = 0, foot = 0;
        int lost = 0;
        List<Double> tps = new ArrayList<>();
        double worst = Double.POSITIVE_INFINITY, gap = 0;
        double[] windows = new double[(int) (seconds / 10)]; // 10초 구간별 TPS
        for (Bot b : bots) {
            chunks += b.chunks.get() - chunks0[b.index];
            corrections += Math.max(0, b.corrections.get() - corrections0[b.index] - expectedTeleports);
            fill += b.fillSum / Math.max(1, b.samples);
            foot += b.footSum / Math.max(1, b.samples);
            if (b.closed) lost++;
            // 시간 패킷은 20틱마다 한 번 전송된다. 마지막 패킷 이후의 멈춤도 포함하도록 구간 끝을 함께 계산한다.
            List<Long> times = new ArrayList<>();
            synchronized (b.timePackets) {
                for (long[] t : b.timePackets) if (t[0] >= t0 && t[0] <= t1) times.add(t[0]);
            }
            tps.add(Math.min(20.0, times.size() * 20.0 / seconds));
            for (long t : times) {
                int window = (int) ((t - t0) / 10_000_000_000L);
                if (window < windows.length) windows[window] += 2.0 / o.bots;
            }
            for (int i = 1; i < times.size(); i++) gap = Math.max(gap, (times.get(i) - times.get(i - 1)) / 1e6);
            if (times.isEmpty()) gap = Math.max(gap, seconds * 1000);
            else gap = Math.max(gap, Math.max((times.getFirst() - t0) / 1e6, (t1 - times.getLast()) / 1e6));
            for (int i = 5; i < times.size(); i++) worst = Math.min(worst, 100e9 / (times.get(i) - times.get(i - 5)));
        }
        if (Double.isInfinite(worst)) worst = 0;
        double meanTps = tps.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        String byWindow = java.util.Arrays.stream(windows).mapToObj(w -> String.format(Locale.ROOT, "%.1f", w)).collect(java.util.stream.Collectors.joining(","));
        String json = String.format(Locale.ROOT,
            "{\"time\":\"%s\",\"label\":\"%s\",\"scenario\":\"%s\",\"cpu\":\"%s\",\"bots\":%d,\"joined\":%d,\"seconds\":%.1f,\"start_s\":%.1f,\"tps\":%.2f,\"tps_min_100t\":%.2f,\"max_time_gap_ms\":%.0f,"
                + "\"chunks_per_s\":%.1f,\"view_fill\":%.3f,\"foot_fill\":%.3f,\"corrections\":%d,\"lost\":%d,\"cpu_pct\":%s,\"peak_mem_gb\":%.2f,\"log_errors\":%d,\"alive\":%b,\"tps_by_10s\":[%s]}",
            Instant.now(), o.label, o.scenario, o.cpu, o.bots, o.bots - joined.getCount(), seconds, startSeconds, meanTps, Math.min(20, worst), gap,
            chunks / seconds, fill / o.bots, foot / o.bots, corrections, lost, alive ? String.format(Locale.ROOT, "%.0f", cpu) : "null",
            memory / 1073741824.0, errors.get(), alive, byWindow);
        json = json.substring(0, json.length() - 1) + String.format(Locale.ROOT,
            ",\"driver_cpu_pct\":%.1f,\"rx_bytes\":%d,\"tx_bytes\":%d,\"entries\":%d,\"playing\":%d}",
            driverCpu, rx, tx, entries, playing);
        System.out.println(json);
        System.out.printf("  사망 %d회%n", bots.stream().mapToLong(b -> b.deaths.get()).sum());
        for (Bot b : bots) if (b.closed) System.out.println("  " + b.name + ": " + b.closeReason);
        Files.createDirectories(o.result.getParent());
        Files.writeString(o.result, json + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);

        if (SOAK) {
            for (Bot bot : bots) {
                bot.velX = 0;
                bot.velZ = 0;
            }
            for (int s = 1; s <= 60; ++s) {
                Thread.sleep(1000);
                int partial = 0, ground = 0, offline = 0;
                for (Bot bot : bots) {
                    if (bot.closed || !bot.inPlay) {
                        offline++;
                        continue;
                    }
                    bot.sample();
                    if (bot.incomplete > 0) partial++;
                    if (bot.missing > 0) ground++;
                }
                System.out.println("SETTLE " + s + " " + partial + " " + ground + " " + offline);
            }
        }
        ticker.shutdownNow();
        stopBots(bots);
        if (alive) {
            if (o.endCommand != null) console.write((o.endCommand.replace(";", "\n") + "\n").getBytes(StandardCharsets.UTF_8)); // 결과는 서버 로그에 남는다
            console.write("stop\n".getBytes(StandardCharsets.UTF_8));
            console.flush();
            if (!server.waitFor(60, TimeUnit.SECONDS)) server.destroyForcibly().waitFor();
        }
        System.exit(server.exitValue());
    }

    /** 스폰 주변을 바꾸면서 봇 절반을 번갈아 내보냈다가 불러들여, 바뀐 청크를 다시 받게 한다. */
    static void mutate(OutputStream console, List<Bot> bots, int second) throws IOException {
        var random = new java.util.Random(second);
        String[] blocks = {"glowstone", "stone", "air", "chest", "water", "oak_sign", "light[level=9]", "tinted_glass"};
        String[] biomes = {"desert", "jungle", "plains", "snowy_plains"};
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            int x = random.nextInt(160) - 80, y = random.nextInt(200) - 40, z = random.nextInt(160) - 80;
            text.append(String.format("fill %d %d %d %d %d %d %s%n", x, y, z, x + random.nextInt(4), y + random.nextInt(4), z + random.nextInt(4), blocks[random.nextInt(blocks.length)]));
            if (i % 8 == 0) text.append(String.format("fillbiome %d %d %d %d %d %d %s%n", x, y, z, x + 8, y + 8, z + 8, biomes[random.nextInt(biomes.length)]));
        }
        console.write(text.toString().getBytes(StandardCharsets.UTF_8));
        if (second % 3 == 0) {
            int away = second / 3 % 2;
            for (Bot b : bots) teleport(console, b, b.index % 2 == away ? 1000 : b.index % 16 - 8, 0);
        }
        console.flush();
    }

    // ------------------------------------------------------------------ 흩어진 봇의 활동

    /** 앞의 10명은 400블록 간격, 나머지는 3000블록 간격으로 떨어져 활동한다. */
    static double hubX(Bot b) {
        return b.index < 10 ? 400.0 * b.index : 3000.0 * (b.index % 8 + 1);
    }

    static double hubZ(Bot b) {
        return b.index < 10 ? 0 : 3000.0 * (b.index / 8);
    }

    static void buildHub(OutputStream console, Bot b) throws IOException {
        int x = (int) hubX(b), z = (int) hubZ(b), y = FLY_Y - 1;
        StringBuilder text = new StringBuilder();
        text.append(String.format("fill %d %d %d %d %d %d stone%n", x - 60, y, z - 60, x + 60, y, z + 60));
        for (String item : List.of("sand 64", "redstone_block 64", "hopper 16", "chest 16", "oak_sapling 64", "water_bucket", "bone_meal 64", "tnt 16", "flint_and_steel")) {
            text.append("give ").append(b.name).append(' ').append(item).append('\n');
        }
        if (b.index % 2 == 1) text.append("gamemode survival ").append(b.name).append('\n');
        // 관찰자 두 개를 마주 보게 놓으면 끝나지 않는 레드스톤 신호가 만들어진다.
        text.append(String.format("setblock %d %d %d observer[facing=east]%n", x, y + 1, z));
        text.append(String.format("setblock %d %d %d observer[facing=west]%n", x + 1, y + 1, z));
        text.append(String.format("setblock %d %d %d sticky_piston[facing=up]%n", x - 1, y + 1, z));
        text.append(String.format("setblock %d %d %d redstone_wire%n", x + 2, y + 1, z));
        for (int i = 0; i < 4; i++) text.append(String.format("setblock %d %d %d hopper[facing=east]{Items:[{Slot:0b,id:\"minecraft:stone\",count:64}]}%n", x + i, y + 1, z + 4));
        text.append(String.format("setblock %d %d %d chest%n", x + 4, y + 1, z + 4));
        text.append(String.format("setblock %d %d %d spawner{SpawnData:{entity:{id:\"minecraft:zombie\"}},Delay:20s}%n", x + 8, y + 1, z + 8));
        text.append(String.format("setblock %d %d %d sculk_sensor%n", x - 4, y + 1, z));
        console.write(text.toString().getBytes(StandardCharsets.UTF_8));
        console.flush();
    }

    static void scatter(OutputStream console, List<Bot> bots, int second) throws IOException {
        var random = new java.util.Random(second * 31L);
        String[] mobs = {"zombie", "villager", "creeper", "cow", "skeleton", "tnt", "minecart", "oak_boat", "iron_golem", "slime", "enderman", "wolf",
            "lightning_bolt", "experience_orb", "phantom", "bee", "allay", "fox", "witch", "pillager", "chicken", "ender_dragon", "wither", "armor_stand"};
        StringBuilder text = new StringBuilder();
        for (Bot b : bots) {
            double hx = hubX(b), hz = hubZ(b);
            if (b.index < 10) { // 옆 봇의 자리까지 왕복하면서 region 을 합치고 나눈다.
                b.velX = second / 40 % 2 == 0 ? 20 : -20;
                b.velZ = 0;
            } else { // 자기 자리 주위를 달린다.
                double a = 0.14 * second;
                b.velX = (hx + 40 * Math.cos(a) - b.x) / 2;
                b.velZ = (hz + 40 * Math.sin(a) - b.z) / 2;
                double speed = Math.hypot(b.velX, b.velZ);
                if (speed > 8) { // 리스폰하거나 다른 곳으로 옮겨진 봇은 scatter 가 되돌릴 때까지 기다린다.
                    b.velX = b.velX / speed * 8;
                    b.velZ = b.velZ / speed * 8;
                }
            }
            for (int i = 0; i < 3; i++) b.act(random);
            if (b.index % 6 == second % 6) {
                int x = (int) hx + random.nextInt(60) - 30, z = (int) hz + random.nextInt(60) - 30;
                String mob = mobs[random.nextInt(mobs.length)];
                if (random.nextInt(8) != 0 && (mob.equals("ender_dragon") || mob.equals("wither"))) mob = "zombie";
                text.append(String.format("summon %s %d %d %d%n", mob, x, FLY_Y, z));
                String[] blocks = {"water", "lava", "sand", "air", "fire", "oak_sapling", "campfire", "stone", "redstone_block", "slime_block"};
                text.append(String.format("fill %d %d %d %d %d %d %s%n", x, FLY_Y, z, x + 2, FLY_Y + random.nextInt(3), z + 2, blocks[random.nextInt(blocks.length)]));
            }
        }
        // 한 명씩 차례로: 다른 봇에게 순간이동, 네더로 이동, 사망, 재접속. 10초 뒤 자기 자리로 돌아온다.
        int turn = second / 5;
        Bot one = bots.get(turn * 7 % bots.size());
        if (second % 5 == 0) {
            switch (turn % 4) {
                case 0 -> text.append("minecraft:tp ").append(one.name).append(' ').append(bots.get((one.index + 23) % bots.size()).name).append('\n');
                case 1 -> text.append(String.format("fill %d %d %d %d %d %d nether_portal%n", (int) one.x - 6, FLY_Y, (int) one.z - 6, (int) one.x + 6, FLY_Y + 1, (int) one.z + 6));
                case 2 -> text.append("kill ").append(one.name).append('\n');
                default -> one.reconnectForTest();
            }
            if (turn >= 2) {
                Bot back = bots.get((turn - 2) * 7 % bots.size());
                text.append(String.format(Locale.ROOT, "minecraft:tp %s %.1f %d %.1f%n", back.name, hubX(back) + 20, FLY_Y, hubZ(back)));
            }
        }
        if (second % 60 == 30) { // 절반이 서로의 자리로 모였다가 흩어진다.
            for (Bot b : bots) if (b.index >= 10 && b.index % 2 == 0) teleport(console, b, hubX(bots.get(b.index + 1)) + 10, hubZ(bots.get(b.index + 1)));
        } else if (second % 60 == 50) {
            for (Bot b : bots) if (b.index >= 10 && b.index % 2 == 0) teleport(console, b, hubX(b), hubZ(b));
        }
        console.write(text.toString().getBytes(StandardCharsets.UTF_8));
        console.flush();
    }

    static int group(Bot bot, int count) {
        return bot.index * 100 / count;
    }

    // Both directions cover the same 32 s at 20 blocks/s, regardless of hub spacing.
    static void startCrossing(OutputStream console, Bot bot, double spacing, int row, boolean westbound) throws IOException {
        teleport(console, bot, ROUTE_OFFSET + spacing + (westbound ? 640 : 0),
                ROUTE_OFFSET + spacing * row + 6 + bot.index);
    }

    // Local vanilla workload only. It does not exercise plugin protection, trades or mod recipes.
    static void mix(OutputStream console, List<Bot> bots, int second) throws IOException {
        if (PLAZA) {
            for (int i = 0; i < 30; i++) {
                Bot bot = bots.get(i);
                double angle = 2 * Math.PI * i / 30 + second * .15;
                bot.velX = Math.clamp(36 * Math.cos(angle) - bot.x, -6, 6);
                bot.velZ = Math.clamp(36 * Math.sin(angle) - bot.z, -6, 6);
            }
        } else if (Boolean.getBoolean("blast.bench.crossing")) {
            int spacing = 16 * Integer.getInteger("blast.bench.stride", 40);
            int row = 1 + (bots.size() * 3 + 99) / 100;
            int phase = SOAK ? second % 120 : second;
            boolean westbound = (phase >= 60) != SHIFT_ROUTE;
            for (int i = 0; i < Integer.getInteger("blast.bench.travellers", 1); i++) {
                Bot traveller = bots.get(i);
                if (phase == 60 || (phase == 0 && second > 0)) startCrossing(console, traveller, spacing, row, westbound);
                if (phase == 5 || phase == 65) traveller.velX = westbound ? -20 : 20;
                if (phase == 37 || phase == 97) traveller.velX = 0;
                if (phase == 39 || phase == 99) teleport(console, traveller, ROUTE_OFFSET + 8, ROUTE_OFFSET + i);
            }
        }
        var random = new java.util.Random(second);
        StringBuilder commands = new StringBuilder();
        for (Bot bot : bots) {
            int group = group(bot, bots.size());
            if (group < 30 || group >= 90 || second < 5) continue;
            int x = (int) bot.x, z = (int) bot.z, y = FLY_Y - 1;
            if (second == 5) {
                commands.append("fill %d %d %d %d %d %d stone%n".formatted(x-4,y,z-4,x+4,y,z+4));
                commands.append("give ").append(bot.name).append(" stone 64\n");
            } else if (group < 55) {
                bot.act(random);
            } else if (group < 75 && second % 10 == 6) {
                if (!FIXED_MOBS && !Boolean.getBoolean("blast.bench.omitZombieWave"))
                    commands.append("summon zombie %d %d %d%n".formatted(x,FLY_Y,z));
            } else if (group >= 75 && second % 10 == 7) {
                if (Boolean.getBoolean("blast.bench.localHoppers")) {
                    commands.append("loadsample hopper %d %d %d %d %d%n".formatted(x,y+1,z+3,second,bot.index));
                    continue;
                }
                commands.append("setblock %d %d %d chest%n".formatted(x,y+1,z+3));
                commands.append("setblock %d %d %d hopper[facing=east]%n".formatted(x-1,y+1,z+3));
                commands.append("item replace block %d %d %d container.0 with stone 16%n".formatted(x-1,y+1,z+3));
            }
        }
        boolean frequent = Boolean.getBoolean("blast.bench.frequentReconnect");
        // In the plaza allow two seconds between the head count and the scheduled disconnect.
        if (frequent ? second >= 4 && second <= 114 && second % 2 == 0 : second % 20 == (PLAZA ? 12 : 10)) {
            int turn = frequent ? (second - 4) / 2 : second / 20;
            Bot one = bots.get(bots.size() - 1 - turn % Math.max(1, bots.size() / 10));
            one.reconnectForTest();
        }
        console.write(commands.toString().getBytes(StandardCharsets.UTF_8));
        console.flush();
    }

    static void teleport(OutputStream console, Bot bot, double x, double z) throws IOException {
        console.write(String.format(Locale.ROOT, "minecraft:tp %s %.1f %d %.1f%n", bot.name, x, FLY_Y, z).getBytes(StandardCharsets.UTF_8));
        console.flush();
    }
}
