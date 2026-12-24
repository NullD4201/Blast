package blast;

import java.util.List;
import java.util.Locale;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.bukkit.configuration.file.YamlConfiguration;

/** blast-config/blast.yml 가운데 Blast 가 추가한 설정. */
public final class BlastConfig {
    private static final Logger LOGGER = LogManager.getLogger("Blast");

    /** 블록 변경으로 생긴 빛 계산을 실행할 스레드. */
    public enum LightMode {
        /** 월드를 틱하는 스레드에서 바로 계산한다. */
        REGION,
        /** 바닐라처럼 별도의 빛 스레드에서 계산한다. */
        VANILLA
    }

    /** 여러 플레이어가 청크 패킷을 공유할지 여부. */
    public enum PacketSharing {
        /** 패킷 내용을 직접 수정하는 플러그인(ProtocolLib)이 없을 때만 공유한다. */
        AUTO, ON, OFF
    }

    public static volatile LightMode lightMode = LightMode.VANILLA;
    public static volatile PacketSharing packetSharing = PacketSharing.AUTO;
    public static volatile long packetCacheBytes = 256L << 20;
    public static volatile boolean nearestPlayerFirst = true;
    /** region 의 틱이 50ms 를 넘는 동안 플레이어에게서 먼 새 청크를 천천히 생성한다. */
    public static volatile boolean slowGenerationWhenBehind = true;

    /** false 이면 월드마다 region 을 하나만 만들고 스레드 하나로 모두 틱한다. 월드를 만들 때 정해진다. */
    public static volatile boolean regionThreading = true;
    /** region 을 틱하는 스레드 수. 0 이하이면 프로세서 수의 1/4 을 사용한다. */
    public static volatile int regionThreads = 0;

    private static boolean loaded;

    private BlastConfig() {}

    public static void read(final YamlConfiguration config) {
        config.addDefault("region-threading.enabled", true);
        config.addDefault("region-threading.threads", 0);
        if (!loaded) {
            // 실행 중에는 region 구조를 바꿀 수 없으므로 재시작해야 바뀐다.
            regionThreading = config.getBoolean("region-threading.enabled", true);
            regionThreads = config.getInt("region-threading.threads", 0);
            loaded = true;
        }
        // 빛 실행기는 월드를 만들 때 정해지므로 light.mode 는 재시작해야 바뀐다.
        lightMode = option(config, "light.mode", LightMode.VANILLA, LightMode::valueOf);
        packetSharing = option(config, "chunk-packets.share", PacketSharing.AUTO, PacketSharing::valueOf);
        config.addDefault("chunk-packets.cache-megabytes", 256);
        packetCacheBytes = Math.max(0L, config.getLong("chunk-packets.cache-megabytes", 256L)) << 20;
        config.addDefault("chunk-generation.nearest-player-first", true);
        nearestPlayerFirst = config.getBoolean("chunk-generation.nearest-player-first", true);
        config.addDefault("chunk-generation.slow-down-when-behind", true);
        slowGenerationWhenBehind = config.getBoolean("chunk-generation.slow-down-when-behind", true);
        config.setComments("chunk-generation.slow-down-when-behind", List.of("true: 틱이 50ms 를 넘는 동안 먼 곳의 새 청크를 천천히 생성해 TPS 를 유지, false: 항상 최대 속도로 생성"));
        config.setComments("region-threading.enabled", List.of("false: 월드를 나누지 않고 스레드 하나로 틱하는 안전 모드 (재시작 필요)"));
        config.setComments("region-threading.threads", List.of("0: 프로세서 수의 1/4 (최소 1)"));
        config.setComments("light.mode", List.of("vanilla: 별도의 빛 스레드에서 계산, region: 월드를 틱하는 스레드에서 바로 계산. region 은 틱 시간을 더 사용한다 (재시작 필요)"));
        config.setComments("chunk-packets.share", List.of("auto: ProtocolLib 이 있으면 공유하지 않음, on: 항상 공유, off: 공유하지 않음"));
    }

    private static <E extends Enum<E>> E option(final YamlConfiguration config, final String path, final E def,
                                                final java.util.function.Function<String, E> parser) {
        final String name = def.name().toLowerCase(Locale.ROOT);
        config.addDefault(path, name);
        // YAML 1.1 은 on/off 를 참/거짓으로 읽는다.
        String value = String.valueOf(config.get(path, name));
        if (value.equals("true")) {
            value = "on";
        } else if (value.equals("false")) {
            value = "off";
        }
        try {
            return parser.apply(value.toUpperCase(Locale.ROOT));
        } catch (final IllegalArgumentException ex) {
            LOGGER.warn("Unknown value '{}' for {}, using '{}'", value, path, name);
            return def;
        }
    }
}
