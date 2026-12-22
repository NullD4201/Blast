package blast.chunk;

import blast.BlastConfig;
import ca.spottedleaf.moonrise.patches.chunk_system.level.ChunkSystemServerLevel;
import ca.spottedleaf.moonrise.patches.starlight.light.SWMRNibbleArray;
import io.netty.buffer.Unpooled;
import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.bukkit.Bukkit;

/**
 * 청크 패킷을 한 번 만들어 여러 플레이어에게 재사용한다.
 *
 * <p>변경 알림을 받아 폐기하지 않고, 보낼 때마다 섹션·높이맵·블록 엔티티·빛이 만들 때와 같은지 대조한다. 플러그인이나
 * 모드가 어떤 경로로 청크를 바꾸더라도 오래된 내용을 보내지 않기 위해서다.
 */
public final class ChunkPacketCache {
    private static final Logger LOGGER = LogManager.getLogger("Blast");
    /** 재사용할 때마다 새로 만든 패킷과 바이트 단위로 비교한다. 개발용이며 매우 느리다. */
    private static final boolean VERIFY = Boolean.getBoolean("blast.verifyChunkPackets");
    private static final long MAX_IDLE_NANOS = 60_000_000_000L;

    public static final LongAdder BUILT = new LongAdder();
    public static final LongAdder REUSED = new LongAdder();
    public static final LongAdder COMPRESSIONS_SAVED = new LongAdder();
    private static final LongAdder MISMATCHED = new LongAdder();

    /** 최근에 사용한 순서. 자기 자신을 잠금으로 사용한다. */
    private static final LinkedHashMap<Entry, Entry> ENTRIES = new LinkedHashMap<>(256, 0.75F, true);
    private static long usedBytes;

    public static final class Entry {
        private final WeakReference<LevelChunk> chunk;
        private final ClientboundLevelChunkWithLightPacket packet;
        private final Object[] parts;
        private final int[] versions;
        private final long bytes;
        private long lastUsed = System.nanoTime();

        private Entry(final LevelChunk chunk, final ClientboundLevelChunkWithLightPacket packet, final Object[] parts, final int[] versions) {
            this.chunk = new WeakReference<>(chunk);
            this.packet = packet;
            this.parts = parts;
            this.versions = versions;
            final long content = packet.chunkData().getReadBuffer().readableBytes()
                + 2048L * (packet.lightData().skyUpdates().size() + packet.lightData().blockUpdates().size());
            // 패킷 내용, 압축 전 사본, 압축 결과를 합한 추정치
            this.bytes = 1024L + content * 9L / 4L;
        }
    }

    private ChunkPacketCache() {}

    private static boolean isEnabled(final ServerLevel level) {
        // Anti-Xray 는 이웃 청크까지 보고 플레이어 권한별로 내용을 바꾸므로 공유하지 않는다.
        if (BlastConfig.packetCacheBytes == 0L || level.paperConfig().anticheat.antiXray.enabled) {
            return false;
        }
        return switch (BlastConfig.packetSharing) {
            case ON -> true;
            case OFF -> false;
            case AUTO -> !Bukkit.getPluginManager().isPluginEnabled("ProtocolLib");
        };
    }

    /** 청크를 보낼 패킷을 구한다. 청크를 소유한 틱 스레드에서 호출해야 한다. */
    public static ClientboundLevelChunkWithLightPacket get(final ServerLevel level, final LevelChunk chunk, final boolean modifyBlocks) {
        final NearestPlayers players = ((ChunkSystemServerLevel)level).moonrise$getChunkTaskScheduler().nearestPlayers;
        if (!isEnabled(level) || !players.isShared(chunk.getPos().x(), chunk.getPos().z(), level.getServer().getPlayerList().getViewDistance() + 2)) {
            return create(level, chunk, modifyBlocks);
        }

        final Object[] parts = parts(chunk);
        final int[] versions = versions(chunk, parts);
        final Entry cached = chunk.blast$packetCache;
        if (cached != null) {
            if (Arrays.equals(cached.versions, versions) && sameParts(cached.parts, parts) && cached.packet.chunkData().blast$matches(chunk)) {
                synchronized (ENTRIES) {
                    cached.lastUsed = System.nanoTime();
                    ENTRIES.get(cached); // 최근 사용으로 표시
                }
                REUSED.increment();
                if (VERIFY) {
                    verify(level, chunk, cached.packet);
                }
                return cached.packet;
            }
            remove(chunk);
        }

        final ClientboundLevelChunkWithLightPacket packet = create(level, chunk, modifyBlocks);
        if (packet.getExtraPackets().isEmpty()) {
            packet.chunkData().blast$sharedCompression = new SharedCompression();
            add(chunk, new Entry(chunk, packet, parts, versions));
        }
        return packet;
    }

    private static ClientboundLevelChunkWithLightPacket create(final ServerLevel level, final LevelChunk chunk, final boolean modifyBlocks) {
        BUILT.increment();
        return new ClientboundLevelChunkWithLightPacket(chunk, level.getLightEngine(), null, null, modifyBlocks);
    }

    // 버전은 패킷을 만들기 전에 읽는다. 만드는 도중 빛이 바뀌면 다음 대조에서 달라진 것으로 판정된다.
    private static Object[] parts(final LevelChunk chunk) {
        final LevelChunkSection[] sections = chunk.getSections();
        final SWMRNibbleArray[] block = chunk.starlight$getBlockNibbles();
        final SWMRNibbleArray[] sky = chunk.starlight$getSkyNibbles();
        final Object[] ret = new Object[sections.length * 2 + block.length + sky.length];
        int i = 0;
        for (final LevelChunkSection section : sections) {
            ret[i++] = section.getStates();
            ret[i++] = section.getBiomes();
        }
        System.arraycopy(block, 0, ret, i, block.length);
        System.arraycopy(sky, 0, ret, i + block.length, sky.length);
        return ret;
    }

    private static int[] versions(final LevelChunk chunk, final Object[] parts) {
        final LevelChunkSection[] sections = chunk.getSections();
        final int[] ret = new int[parts.length + sections.length];
        for (int i = 0; i < parts.length; ++i) {
            ret[i] = switch (parts[i]) {
                case PalettedContainer<?> container -> container.blast$version;
                case SWMRNibbleArray nibble -> nibble.blast$getVersion();
                case null, default -> 0;
            };
        }
        for (int i = 0; i < sections.length; ++i) {
            ret[parts.length + i] = sections[i].blast$packetCounts();
        }
        return ret;
    }

    private static boolean sameParts(final Object[] a, final Object[] b) {
        if (a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; ++i) {
            if (a[i] != b[i]) {
                return false;
            }
        }
        return true;
    }

    private static void add(final LevelChunk chunk, final Entry entry) {
        synchronized (ENTRIES) {
            chunk.blast$packetCache = entry;
            ENTRIES.put(entry, entry);
            usedBytes += entry.bytes;

            final long now = System.nanoTime();
            for (final Iterator<Entry> iterator = ENTRIES.keySet().iterator(); iterator.hasNext();) {
                final Entry eldest = iterator.next();
                if (usedBytes <= BlastConfig.packetCacheBytes && now - eldest.lastUsed < MAX_IDLE_NANOS) {
                    break;
                }
                iterator.remove();
                usedBytes -= eldest.bytes;
                final LevelChunk owner = eldest.chunk.get();
                if (owner != null && owner.blast$packetCache == eldest) {
                    owner.blast$packetCache = null;
                }
            }
        }
    }

    /** 청크가 언로드되거나 내용이 바뀌었을 때 보관한 패킷을 버린다. */
    public static void remove(final LevelChunk chunk) {
        if (chunk.blast$packetCache == null) {
            return;
        }
        synchronized (ENTRIES) {
            final Entry entry = chunk.blast$packetCache;
            chunk.blast$packetCache = null;
            if (entry != null && ENTRIES.remove(entry) != null) {
                usedBytes -= entry.bytes;
            }
        }
    }

    private static void verify(final ServerLevel level, final LevelChunk chunk, final ClientboundLevelChunkWithLightPacket cached) {
        final byte[] expected = encode(level, new ClientboundLevelChunkWithLightPacket(chunk, level.getLightEngine(), null, null, false));
        if (!Arrays.equals(expected, encode(level, cached))) {
            MISMATCHED.increment();
            LOGGER.error("Shared chunk packet differs from a fresh one at {} in {}", chunk.getPos(), level.dimension().identifier());
        }
    }

    private static byte[] encode(final ServerLevel level, final ClientboundLevelChunkWithLightPacket packet) {
        final RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());
        ClientboundLevelChunkWithLightPacket.STREAM_CODEC.encode(buf, packet);
        final byte[] ret = new byte[buf.readableBytes()];
        buf.readBytes(ret);
        return ret;
    }

    /** 관리자용 요약. */
    public static String stats() {
        final long entries;
        final long bytes;
        synchronized (ENTRIES) {
            entries = ENTRIES.size();
            bytes = usedBytes;
        }
        return "built=" + BUILT.sum() + " reused=" + REUSED.sum() + " compressions-saved=" + COMPRESSIONS_SAVED.sum()
            + " cached=" + entries + " (~" + (bytes >> 20) + " MB)" + (VERIFY ? " mismatched=" + MISMATCHED.sum() : "");
    }
}
