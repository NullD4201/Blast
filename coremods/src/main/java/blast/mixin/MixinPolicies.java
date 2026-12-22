package blast.mixin;

import blast.mixin.api.BlastMixinPolicy;
import blast.mixin.api.MixinRules;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import net.neoforged.fml.jarcontents.JarContents;
import net.neoforged.fml.loading.LoadingModList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Reads the rules of mods. This happens before their classes can be loaded normally. */
final class MixinPolicies {

    private static final Logger LOGGER = LoggerFactory.getLogger("Blast");
    private static final String SERVICE = "META-INF/services/" + BlastMixinPolicy.class.getName();

    private MixinPolicies() {}

    /** Classes of one mod that only this class uses. The mod gets its own copies later. */
    private static final class Loader extends ClassLoader {

        private final JarContents contents;

        Loader(final JarContents contents) {
            super(BlastMixinPolicy.class.getClassLoader());
            this.contents = contents;
        }

        @Override
        protected Class<?> findClass(final String name) throws ClassNotFoundException {
            final byte[] content;
            try {
                content = this.contents.readFile(name.replace('.', '/') + ".class");
            } catch (final IOException ex) {
                throw new ClassNotFoundException(name, ex);
            }
            if (content == null) {
                throw new ClassNotFoundException(name);
            }
            return this.defineClass(name, content, 0, content.length);
        }
    }

    static List<MixinRule> load(final LoadingModList mods) {
        final List<MixinRule> ret = new ArrayList<>();
        for (final var info : mods.getModFiles()) {
            if (info.getMods().isEmpty()) {
                continue;
            }
            final String mod = info.getMods().getFirst().getModId();
            final JarContents contents = info.getFile().getContents();
            try {
                final byte[] services = contents.readFile(SERVICE);
                if (services == null) {
                    continue;
                }
                final Loader loader = new Loader(contents);
                for (final String line : new String(services, StandardCharsets.UTF_8).split("\\R")) {
                    final String name = line.replaceFirst("#.*", "").strip();
                    if (!name.isEmpty()) {
                        final List<MixinRule> rules = new ArrayList<>();
                        ((BlastMixinPolicy) loader.loadClass(name).getConstructor().newInstance()).configure(new Collector(mod, rules));
                        ret.addAll(rules);
                        LOGGER.info("{} has {} rules for Mixins", mod, rules.size());
                    }
                }
            } catch (final Exception | LinkageError ex) {
                LOGGER.error("Could not read the rules for Mixins of {}, so they are not applied", mod, ex);
            }
        }
        // the first matching rule is used
        ret.sort(Comparator.comparingInt(rule -> switch (rule.action()) {
            case DISABLE -> 0;
            case SERIALIZE -> 1;
            case PARALLEL, AUTO -> 2;
        }));
        return List.copyOf(ret);
    }

    private record Collector(String source, List<MixinRule> rules) implements MixinRules {

        @Override
        public Mod mod(final String modId) {
            return this.new Rules(Objects.requireNonNull(modId, "modId"), null);
        }

        @Override
        public Mod mod(final String modId, final String versions) {
            MixinRule.range(Objects.requireNonNull(versions, "versions"));
            return this.new Rules(Objects.requireNonNull(modId, "modId"), versions);
        }

        private final class Rules implements Mod {

            private final String mod;
            private final String versions;

            Rules(final String mod, final String versions) {
                this.mod = mod;
                this.versions = versions;
            }

            @Override
            public Mixin mixin(final String className) {
                return new Rule(this, Objects.requireNonNull(className, "className"), null);
            }

            Mod add(final Rule rule, final MixinControl.Action action, final String reason) {
                Collector.this.rules.add(new MixinRule(Collector.this.source, this.mod, this.versions, rule.mixin, rule.handler, action, reason));
                return this;
            }
        }

        private record Rule(Rules rules, String mixin, String handler) implements Mixin {

            @Override
            public Target handler(final String methodName) {
                return new Rule(this.rules, this.mixin, Objects.requireNonNull(methodName, "methodName"));
            }

            @Override
            public Mod disable(final String reason) {
                return this.rules.add(this, MixinControl.Action.DISABLE, reason);
            }

            @Override
            public Mod serialize(final String reason) {
                return this.rules.add(this, MixinControl.Action.SERIALIZE, reason);
            }

            @Override
            public Mod parallel(final String reason) {
                return this.rules.add(this, MixinControl.Action.PARALLEL, reason);
            }
        }
    }
}
