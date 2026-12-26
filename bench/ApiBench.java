import io.netty.buffer.ByteBuf;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.configuration.ConfigurationProtocols;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.login.LoginProtocols;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Blast API 의 자동 시험. 서버의 시험 플러그인(bench/api)이 로그에 "APIASK 번호 봇 질문" 을 쓰면, 접속한 봇이 실제로 받은 패킷을 기준으로
 * 답하거나 요청한 행동을 하고 콘솔 명령어로 결과를 알려 준다.
 *
 * <pre>java -cp ... bench/ApiBench.java 서버폴더 서버jar 포트 [데이터 팩 폴더]</pre>
 */
public final class ApiBench {

    static final class Client extends BlastBench.Bot {
        final Map<BlockPos, BlockState> blocks = new ConcurrentHashMap<>();
        final Set<Integer> entities = ConcurrentHashMap.newKeySet();
        final Set<UUID> tab = ConcurrentHashMap.newKeySet();
        final Map<Long, Integer> chunkCount = new ConcurrentHashMap<>();
        /** 엔티티마다 마지막으로 받은 이름표·장비·발광 패킷의 원본 */
        final Map<String, String> raw = new ConcurrentHashMap<>();
        volatile int menu, menuType = -1, menuState;
        volatile String menuTitle = "", ticking = "none";
        final Map<Integer, String> texts = new ConcurrentHashMap<>();
        volatile BlockPos sign;
        private long drainDeadline;

        Client(int index, int port, CountDownLatch joined) {
            super(index, port, joined);
        }

        @Override
        boolean needsWholePackets() {
            return true;
        }

        static int id(String name) {
            Integer id = BlastBench.PLAY_IN.get(name);
            if (id == null) throw new IllegalStateException("없는 패킷: " + name);
            return id;
        }

        static String text(FriendlyByteBuf p) {
            return p.toString(StandardCharsets.UTF_8).replaceAll("[^\\x20-\\x7e\\uac00-\\ud7a3]", "");
        }

        @Override
        void received(int id, FriendlyByteBuf p) {
            if (id == id("level_chunk_with_light")) {
                int x = p.readInt(), z = p.readInt();
                this.blocks.keySet().removeIf(pos -> pos.getX() >> 4 == x && pos.getZ() >> 4 == z);
                this.chunkCount.merge(BlastBench.key(x, z), 1, Integer::sum);
            } else if (id == id("block_update")) {
                var packet = ClientboundBlockUpdatePacket.STREAM_CODEC.decode(new net.minecraft.network.RegistryFriendlyByteBuf(p, net.minecraft.core.RegistryAccess.EMPTY));
                this.blocks.put(packet.getPos().immutable(), packet.getBlockState());
            } else if (id == id("section_blocks_update")) {
                ClientboundSectionBlocksUpdatePacket.STREAM_CODEC.decode(p).runUpdates((pos, state) -> this.blocks.put(pos.immutable(), state));
            } else if (id == id("respawn") || id == id("login")) {
                this.blocks.clear();
                this.entities.clear();
                this.chunkCount.clear();
                this.raw.clear();
                if (id == id("login")) this.tab.clear();
            } else if (id == id("add_entity")) {
                int entity = p.readVarInt();
                this.entities.add(entity);
            } else if (id == id("remove_entities")) {
                for (int n = p.readVarInt(); n > 0; n--) {
                    int entity = p.readVarInt();
                    this.entities.remove(entity);
                    this.raw.keySet().removeIf(key -> key.startsWith(entity + " "));
                }
            } else if (id == id("set_entity_data")) {
                this.raw.merge(p.readVarInt() + " data", hex(p), (a, b) -> a + "|" + b);
            } else if (id == id("set_equipment")) {
                this.raw.put(p.readVarInt() + " equipment", hex(p));
            } else if (id == id("player_info_update")) {
                if ((p.readByte() & 1) != 0) { // 추가. 한 명만 추가하는 패킷만 확인하면 된다.
                    if (p.readVarInt() > 0) this.tab.add(p.readUUID());
                }
            } else if (id == id("player_info_remove")) {
                for (int n = p.readVarInt(); n > 0; n--) this.tab.remove(p.readUUID());
            } else if (id == id("open_screen")) {
                this.menu = p.readVarInt();
                this.menuType = p.readVarInt();
                this.menuTitle = text(p);
            } else if (id == id("container_set_content")) {
                p.readVarInt();
                this.menuState = p.readVarInt();
            } else if (id == id("container_set_slot")) {
                p.readVarInt();
                this.menuState = p.readVarInt();
            } else if (id == id("container_close")) {
                this.menu = 0;
                this.menuType = -1;
                this.menuTitle = "";
            } else if (id == id("open_sign_editor")) {
                this.sign = p.readBlockPos();
            } else if (id == id("ticking_state")) {
                this.ticking = p.readFloat() + " " + p.readBoolean();
            }
        }

        static String hex(ByteBuf p) {
            return io.netty.buffer.ByteBufUtil.hexDump(p);
        }

        String answer(String[] q) throws Exception {
            switch (q[0]) {
                case "block" -> {
                    BlockState state = this.blocks.get(pos(q, 1));
                    return state == null ? "none" : net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
                }
                case "chunks" -> {
                    return String.valueOf(this.chunkCount.getOrDefault(BlastBench.key(Integer.parseInt(q[1]), Integer.parseInt(q[2])), 0));
                }
                case "entity" -> {
                    return String.valueOf(this.entities.contains(Integer.parseInt(q[1])));
                }
                case "entities" -> {
                    return String.valueOf(this.entities.size());
                }
                case "raw" -> {
                    return this.raw.getOrDefault(q[1] + " " + q[2], "none");
                }
                case "find" -> { // 데이터에 이 내용이 있는 엔티티
                    return this.raw.entrySet().stream().filter(entry -> entry.getKey().endsWith(" data") && entry.getValue().contains(q[1]))
                        .map(entry -> entry.getKey().split(" ")[0]).findFirst().orElse("none");
                }
                case "tab" -> {
                    return String.valueOf(this.tab.contains(UUID.fromString(q[1])));
                }
                case "menu" -> {
                    return this.menu == 0 ? "none" : this.menuType + " " + this.menuTitle;
                }
                case "ticking" -> { // 틱 속도와 정지 여부
                    return this.ticking;
                }
                case "walk" -> { // x 방향으로 이동
                    this.x += Double.parseDouble(q[1]);
                    this.tick();
                    return "ok";
                }
                case "sign" -> {
                    return this.sign == null ? "none" : this.sign.toShortString();
                }
                case "click" -> { // 칸 단추 종류(ContainerInput 순서)
                    this.send(BlastBench.PLAY_OUT.get("container_click"), b -> {
                        b.writeVarInt(this.menu);
                        b.writeVarInt(this.menuState);
                        b.writeShort(Integer.parseInt(q[1]));
                        b.writeByte(Integer.parseInt(q[2]));
                        b.writeVarInt(Integer.parseInt(q[3]));
                        b.writeVarInt(0);
                        b.writeBoolean(false);
                    });
                    return "ok";
                }
                case "rename" -> {
                    this.send(BlastBench.PLAY_OUT.get("rename_item"), b -> b.writeUtf(q[1]));
                    return "ok";
                }
                case "close" -> {
                    this.send(BlastBench.PLAY_OUT.get("container_close"), b -> b.writeVarInt(this.menu));
                    this.menu = 0;
                    return "ok";
                }
                case "look" -> { // 방향만 바꾸는 이동
                    var packet = new net.minecraft.network.protocol.game.ServerboundMovePlayerPacket.Rot(Float.parseFloat(q[1]), 0F, false, false);
                    this.send(BlastBench.PLAY_OUT.get("move_player_rot"), b -> net.minecraft.network.protocol.game.ServerboundMovePlayerPacket.Rot.STREAM_CODEC.encode(b, packet));
                    return "ok";
                }
                case "forget" -> { // 다시 접속하면 열린 메뉴가 없다
                    this.menu = 0;
                    return "ok";
                }
                case "dig" -> {
                    var packet = new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, pos(q, 1), Direction.UP, ++this.sequence);
                    this.send(BlastBench.PLAY_OUT.get("player_action"), b -> ServerboundPlayerActionPacket.STREAM_CODEC.encode(b, packet));
                    return "ok";
                }
                case "use" -> {
                    BlockPos pos = pos(q, 1);
                    var packet = new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(pos).add(0, 0.5, 0), Direction.UP, pos, false), ++this.sequence);
                    this.send(BlastBench.PLAY_OUT.get("use_item_on"), b -> ServerboundUseItemOnPacket.STREAM_CODEC.encode(b, packet));
                    return "ok";
                }
                case "command" -> {
                    this.send(BlastBench.PLAY_OUT.get("chat_command"), b -> b.writeUtf(String.join(" ", java.util.Arrays.copyOfRange(q, 1, q.length))));
                    return "ok";
                }
                case "chat" -> {
                    var packet = new net.minecraft.network.protocol.game.ServerboundChatPacket(q[1], java.time.Instant.now(), 0L, java.util.Optional.empty(),
                        new net.minecraft.network.chat.LastSeenMessages.Update(0, new java.util.BitSet(20), (byte) 0));
                    this.send(BlastBench.PLAY_OUT.get("chat"), b -> net.minecraft.network.protocol.game.ServerboundChatPacket.STREAM_CODEC.encode(b, packet));
                    return "ok";
                }
                case "attack" -> {
                    this.send(BlastBench.PLAY_OUT.get("attack"), b -> b.writeVarInt(Integer.parseInt(q[1])));
                    return "ok";
                }
                case "disconnect" -> {
                    this.finishSending();
                    this.drainDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                    return "ok";
                }
                case "drained" -> {
                    if (!this.closed && System.nanoTime() >= this.drainDeadline) {
                        this.closeReason = "timed out waiting for EOF";
                        this.close();
                    }
                    return this.closeReason.isEmpty() ? String.valueOf(this.drained) : "error " + this.closeReason;
                }
                case "ready" -> {
                    return this.closed ? "error " + this.closeReason : String.valueOf(this.inPlay);
                }
                default -> throw new IllegalArgumentException("알 수 없는 질문: " + q[0]);
            }
        }

        static BlockPos pos(String[] q, int from) {
            return new BlockPos(Integer.parseInt(q[from]), Integer.parseInt(q[from + 1]), Integer.parseInt(q[from + 2]));
        }
    }

    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]).toAbsolutePath(), jar = Path.of(args[1]).toAbsolutePath();
        int port = Integer.parseInt(args[2]);
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        BlastBench.ids(LoginProtocols.CLIENTBOUND_TEMPLATE, BlastBench.LOGIN_IN);
        BlastBench.ids(LoginProtocols.SERVERBOUND_TEMPLATE, BlastBench.LOGIN_OUT);
        BlastBench.ids(ConfigurationProtocols.CLIENTBOUND_TEMPLATE, BlastBench.CONFIG_IN);
        BlastBench.ids(ConfigurationProtocols.SERVERBOUND_TEMPLATE, BlastBench.CONFIG_OUT);
        BlastBench.ids(GameProtocols.CLIENTBOUND_TEMPLATE, BlastBench.PLAY_IN);
        BlastBench.ids(GameProtocols.SERVERBOUND_TEMPLATE, BlastBench.PLAY_OUT);

        for (String world : List.of("world", "api_other")) BlastBench.deleteTree(dir.resolve(world));
        Files.writeString(dir.resolve("server.properties"), String.join("\n",
            "online-mode=false", "server-ip=127.0.0.1", "server-port=" + port, "level-seed=1", "level-type=minecraft\\:flat", "generate-structures=false",
            "generator-settings={\"biome\":\"minecraft:plains\",\"layers\":["
                + "{\"block\":\"minecraft:bedrock\",\"height\":1},"
                + "{\"block\":\"minecraft:dirt\",\"height\":2},"
                + "{\"block\":\"minecraft:grass_block\",\"height\":1}]}",
            "view-distance=6", "simulation-distance=6", "gamemode=creative", "force-gamemode=true", "max-players=10", "spawn-protection=0",
            "allow-flight=true", "enforce-secure-profile=false", "difficulty=easy", "pause-when-empty-seconds=-1", ""));
        if (!Files.exists(dir.resolve("bukkit.yml"))) Files.writeString(dir.resolve("bukkit.yml"), "settings:\n  connection-throttle: -1\n");

        if (args.length > 3) {
            Path pack = Path.of(args[3]), target = dir.resolve("world/datapacks/test");
            try (var files = Files.walk(pack)) {
                for (Path file : files.filter(Files::isRegularFile).toList()) {
                    Path copy = target.resolve(pack.relativize(file).toString());
                    Files.createDirectories(copy.getParent());
                    Files.copy(file, copy);
                }
            }
        }

        Process server = new ProcessBuilder(ProcessHandle.current().info().command().orElse("java"), "-Xmx3G", "-XX:ActiveProcessorCount=8",
            "-DreconnectPairs=" + Integer.getInteger("reconnectPairs", 1), "-jar", jar.toString(), "nogui")
            .directory(dir.toFile()).redirectErrorStream(true).start();
        Runtime.getRuntime().addShutdownHook(new Thread(server::destroyForcibly));
        OutputStream console = server.getOutputStream();
        CountDownLatch joined = new CountDownLatch(2), done = new CountDownLatch(1);
        Client[] clients = {new Client(0, port, joined), new Client(1, port, joined)};
        Thread.ofPlatform().daemon().start(() -> {
            try (var reader = new BufferedReader(new InputStreamReader(server.getInputStream(), StandardCharsets.UTF_8));
                 var log = Files.newBufferedWriter(dir.resolve("api.log"))) {
                for (String line; (line = reader.readLine()) != null; ) {
                    log.write(line);
                    log.newLine();
                    log.flush();
                    if (line.contains("Done (")) for (Client client : clients) Thread.ofVirtual().start(client);
                    int ask = line.indexOf("APIASK ");
                    if (ask >= 0) {
                        String[] words = line.substring(ask).trim().split(" ");
                        String answer;
                        try {
                            int index = Integer.parseInt(words[2]);
                            if (words[3].equals("connect")) {
                                if (!clients[index].drained) throw new IllegalStateException("Previous session not closed");
                                // A new client cannot inherit packets, menus or player state from the old socket.
                                clients[index] = new Client(index, port, new CountDownLatch(0));
                                Thread.ofVirtual().start(clients[index]);
                                answer = "ok";
                            } else {
                                answer = clients[index].answer(java.util.Arrays.copyOfRange(words, 3, words.length));
                            }
                        } catch (Exception e) {
                            answer = "error " + e;
                        }
                        write(console, "apianswer " + words[1] + " " + answer);
                    }
                    int result = line.indexOf("APITEST ");
                    if (result >= 0) System.out.println(line.substring(result + 8));
                    if (line.contains("APITEST DONE")) done.countDown();
                }
            } catch (IOException ignored) {
            } finally {
                done.countDown();
            }
        });
        boolean bots = !Boolean.getBoolean("noBots"); // 블록을 추가하는 모드가 있으면 봇이 접속할 수 없다
        if (!joined.await(bots ? 180 : 40, TimeUnit.SECONDS) && bots) {
            System.out.println("봇이 접속하지 못했습니다: " + clients[0].closeReason + " / " + clients[1].closeReason);
        } else {
            write(console, "gamerule advance_time false");
            write(console, "time set midnight"); // 좀비가 햇빛에 타면 결과가 달라진다
            write(console, "apitest " + dir.getFileName() + " " + System.getProperty("only", ""));
            if (!done.await(4, TimeUnit.MINUTES)) System.out.println("시험이 끝나지 않았습니다");
        }
        BlastBench.stopBots(List.of(clients));
        if (server.isAlive()) {
            write(console, "stop");
            if (!server.waitFor(40, TimeUnit.SECONDS)) {
                System.out.println("서버가 종료되지 않아 강제로 종료합니다");
                server.destroyForcibly().waitFor();
            }
        }
        System.exit(0);
    }

    static synchronized void write(OutputStream console, String command) throws IOException {
        console.write((command + "\n").getBytes(StandardCharsets.UTF_8));
        console.flush();
    }
}
