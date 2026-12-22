package blast.mixin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.maven.artifact.versioning.DefaultArtifactVersion;
import org.apache.maven.artifact.versioning.InvalidVersionSpecificationException;
import org.apache.maven.artifact.versioning.VersionRange;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** An entry of {@code blast-config/mixins.yml}. */
public final class MixinRule {

    private static final Logger LOGGER = LoggerFactory.getLogger("Blast");
    private static final Path FILE = Path.of("blast-config", "mixins.yml");
    static final String FILE_NAME = "mixins.yml";
    private static final String TEMPLATE = """
        # 모드의 Mixin 을 제어하는 규칙 (재시작 필요). 적용 결과는 /blast mixins 로 확인
        #
        # rules:
        #   - mod: othermod
        #     mod-version: "[2.1.0,2.2.0)"     # 생략하면 모든 버전
        #     mixin: com.example.othermod.mixin.UnsafeMixin
        #     handler: othermod$onTick         # 생략하면 Mixin 클래스 전체
        #     action: disable                  # disable, serialize, parallel
        #     reason: 규칙을 추가한 이유
        rules: []
        """;

    private final String mod;
    private final String versions;
    private final VersionRange range;
    private final String mixin;
    private final String handler;
    private final MixinControl.Action action;
    private final String reason;
    private final String source;
    private volatile boolean found;

    /** A rule of a {@link blast.mixin.api.BlastMixinPolicy}. */
    MixinRule(final String source, final String mod, final String versions, final String mixin, final String handler, final MixinControl.Action action, final String reason) {
        this.source = source;
        this.mod = mod;
        this.versions = versions;
        this.range = range(versions);
        this.mixin = mixin;
        this.handler = handler;
        this.action = action;
        this.reason = reason;
    }

    static VersionRange range(final String versions) {
        try {
            return versions == null ? null : VersionRange.createFromVersionSpec(versions);
        } catch (final InvalidVersionSpecificationException ex) {
            throw new IllegalArgumentException("Invalid version range '" + versions + "'", ex);
        }
    }

    private MixinRule(final Map<String, String> values) throws InvalidVersionSpecificationException {
        this.source = FILE_NAME;
        this.mod = require(values, "mod");
        this.versions = values.get("mod-version");
        this.range = this.versions == null ? null : VersionRange.createFromVersionSpec(this.versions);
        this.mixin = require(values, "mixin");
        this.handler = values.get("handler");
        this.action = switch (require(values, "action").toLowerCase(Locale.ROOT)) {
            case "disable" -> MixinControl.Action.DISABLE;
            case "serialize" -> MixinControl.Action.SERIALIZE;
            case "parallel" -> MixinControl.Action.PARALLEL;
            default -> throw new IllegalArgumentException("action must be disable, serialize or parallel");
        };
        this.reason = values.getOrDefault("reason", "");
        for (final String key : values.keySet()) {
            if (!List.of("mod", "mod-version", "mixin", "handler", "action", "reason").contains(key)) {
                throw new IllegalArgumentException("unknown key '" + key + "'");
            }
        }
    }

    private static String require(final Map<String, String> values, final String key) {
        final String ret = values.get(key);
        if (ret == null || ret.isEmpty()) {
            throw new IllegalArgumentException("'" + key + "' is missing");
        }
        return ret;
    }

    public String mod() {
        return this.mod;
    }

    public String versions() {
        return this.versions == null ? "" : this.versions;
    }

    public String mixin() {
        return this.mixin;
    }

    /** The method the rule is about, or null if it is about the whole Mixin. */
    public String handler() {
        return this.handler;
    }

    public MixinControl.Action action() {
        return this.action;
    }

    public String reason() {
        return this.reason;
    }

    /** {@code mixins.yml}, or the id of the mod that has the rule. */
    public String source() {
        return this.source;
    }

    /** Whether the mod has the Mixin, or the method once the Mixin was loaded. */
    public boolean found() {
        return this.found;
    }

    void markFound() {
        this.found = true;
    }

    boolean matchesVersion(final String version) {
        return this.range == null || this.range.containsVersion(new DefaultArtifactVersion(version));
    }

    /** Reads the file without a YAML library, because none is available this early. */
    static List<MixinRule> load() {
        final List<MixinRule> ret = new ArrayList<>();
        try {
            if (!Files.exists(FILE)) {
                Files.createDirectories(FILE.getParent());
                Files.writeString(FILE, TEMPLATE);
                return ret;
            }
            Map<String, String> values = null;
            int start = 0;
            boolean rules = false;
            final List<String> lines = Files.readAllLines(FILE);
            for (int i = 0; i <= lines.size(); ++i) {
                String line = i == lines.size() ? "-" : withoutComment(lines.get(i)).strip();
                if (line.isEmpty()) {
                    continue;
                }
                if (!rules && i < lines.size()) {
                    if (!line.startsWith("rules:")) {
                        LOGGER.error("{}:{}: expected 'rules:'", FILE, i + 1);
                        return List.of();
                    }
                    rules = true;
                    continue;
                }
                if (line.startsWith("-")) {
                    if (values != null) {
                        try {
                            ret.add(new MixinRule(values));
                        } catch (final Exception ex) {
                            LOGGER.error("{}:{}: the rule is ignored: {}", FILE, start, ex.getMessage());
                        }
                    }
                    values = new HashMap<>();
                    start = i + 1;
                    line = line.substring(1).strip();
                    if (line.isEmpty()) {
                        continue;
                    }
                }
                final int colon = line.indexOf(':');
                if (colon < 0 || values == null) {
                    LOGGER.error("{}:{}: expected 'key: value'", FILE, i + 1);
                    continue;
                }
                values.put(line.substring(0, colon).strip(), unquote(line.substring(colon + 1).strip()));
            }
        } catch (final IOException ex) {
            LOGGER.error("Could not read {}", FILE, ex);
        }
        return List.copyOf(ret);
    }

    private static String withoutComment(final String line) {
        char quote = 0;
        for (int i = 0; i < line.length(); ++i) {
            final char c = line.charAt(i);
            if (quote != 0) {
                quote = c == quote ? 0 : quote;
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '#' && (i == 0 || Character.isWhitespace(line.charAt(i - 1)))) {
                return line.substring(0, i);
            }
        }
        return line;
    }

    private static String unquote(final String value) {
        final int last = value.length() - 1;
        return last > 0 && (value.charAt(0) == '"' || value.charAt(0) == '\'') && value.charAt(last) == value.charAt(0) ? value.substring(1, last) : value;
    }
}
