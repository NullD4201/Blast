package blast.gate;

import io.papermc.paper.plugin.configuration.PluginMeta;
import io.papermc.paper.plugin.provider.classloader.ConfiguredPluginClassLoader;
import java.io.File;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.neoforged.fml.ModList;
import net.neoforged.neoforgespi.language.IModFileInfo;
import net.neoforged.neoforgespi.language.IModInfo;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.bukkit.command.Command;
import org.bukkit.command.PluginIdentifiableCommand;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;

/** Finds the plugin or mod that a class belongs to, and decides whether its code may run in several regions at once. */
public final class GateOwners {

    private static final Logger LOGGER = LogManager.getLogger("Blast");
    private static final File FILE = new File("blast-config", "threading.yml");

    /** Mods declare that they support regions with {@code blastParallel = true} in {@code [modproperties.<mod id>]}. */
    private static final String MOD_PROPERTY = "blastParallel";
    // handler$abc000$modid$name, the way Mixin names merged handlers
    private static final Pattern MIXIN_HANDLER = Pattern.compile("^[A-Za-z]+\\$[a-z]{3}[0-9a-z]{3}\\$([a-z][a-z0-9_]*)\\$.*");

    /** Commands and menus of the server that use the Bukkit API like a plugin does, for players in any region. */
    public static final GateOwner BUILT_IN = new GateOwner(GateOwner.Kind.PLATFORM, "built-in commands", "");

    static {
        BUILT_IN.setParallel(false, "Bukkit API");
    }

    private static final Map<String, GateOwner> PLUGINS = new ConcurrentHashMap<>();
    private static final Map<String, GateOwner> MODS = new ConcurrentHashMap<>();
    private static volatile YamlConfiguration config = new YamlConfiguration();

    private static final ClassValue<GateOwner> BY_CLASS = new ClassValue<>() {
        @Override
        protected GateOwner computeValue(final Class<?> type) {
            return find(type);
        }
    };

    private static final class ModFiles {
        static final Map<String, GateOwner> BY_MODULE = new ConcurrentHashMap<>();

        static {
            for (final IModFileInfo file : ModList.get().getModFiles()) {
                if (!file.getMods().isEmpty()) {
                    BY_MODULE.put(file.getFile().getId(), mod(file.getMods().getFirst()));
                }
            }
        }
    }

    private GateOwners() {}

    public static GateOwner of(final Class<?> type) {
        // the owner of a mod class is unknown until mods are discovered
        return ModList.get() == null ? GateOwner.PLATFORM : BY_CLASS.get(type);
    }

    private static GateOwner find(final Class<?> type) {
        if (type.getClassLoader() instanceof ConfiguredPluginClassLoader loader) {
            return plugin(loader.getConfiguration());
        }
        if (Command.class.isAssignableFrom(type) && type.getName().startsWith("com.mohistmc.youer.")) {
            return BUILT_IN;
        }
        final String module = type.getModule().getName();
        return module == null ? GateOwner.PLATFORM : ModFiles.BY_MODULE.getOrDefault(module, GateOwner.PLATFORM);
    }

    public static GateOwner of(final Plugin plugin) {
        return plugin instanceof org.purpurmc.purpur.util.MinecraftInternalPlugin ? GateOwner.PLATFORM : plugin(plugin.getPluginMeta());
    }

    public static GateOwner of(final Command command) {
        return command instanceof PluginIdentifiableCommand identifiable ? of(identifiable.getPlugin()) : of(command.getClass());
    }

    private static GateOwner plugin(final PluginMeta meta) {
        final GateOwner known = PLUGINS.get(meta.getName());
        return known != null ? known : PLUGINS.computeIfAbsent(meta.getName(), name -> {
            final GateOwner owner = new GateOwner(GateOwner.Kind.PLUGIN, name, meta.getVersion());
            classify(owner, meta.isFoliaSupported(), "folia-supported");
            return owner;
        });
    }

    private static GateOwner mod(final IModInfo info) {
        final String id = info.getModId();
        if (id.equals("minecraft") || id.equals("neoforge") || id.equals("youer") || id.equals("blast")) {
            return GateOwner.PLATFORM;
        }
        return MODS.computeIfAbsent(id, key -> {
            final GateOwner owner = new GateOwner(GateOwner.Kind.MOD, id, info.getVersion().toString());
            classify(owner, Boolean.TRUE.equals(info.getModProperties().get(MOD_PROPERTY)), MOD_PROPERTY);
            return owner;
        });
    }

    public static @Nullable GateOwner mod(final String id) {
        if (ModList.get() == null) {
            return null;
        }
        final IModFileInfo file = ModList.get().getModFileById(id);
        if (file == null) {
            return null;
        }
        for (final IModInfo info : file.getMods()) {
            if (info.getModId().equals(id)) {
                return mod(info);
            }
        }
        return null;
    }

    private static void classify(final GateOwner owner, final boolean declared, final String declaration) {
        final String section = owner.kind == GateOwner.Kind.PLUGIN ? "plugins" : "mods";
        final YamlConfiguration config = GateOwners.config;
        String mode = null;
        // names may contain dots, so they cannot be used as a path
        final var entries = config.getConfigurationSection(section);
        if (entries != null) {
            for (final Map.Entry<String, Object> entry : entries.getValues(false).entrySet()) {
                if (entry.getKey().equalsIgnoreCase(owner.id)) {
                    mode = String.valueOf(entry.getValue()).toLowerCase(Locale.ROOT);
                }
            }
        }
        final boolean configured = mode != null;
        if (!configured) {
            mode = config.getString("default", "auto").toLowerCase(Locale.ROOT);
        }
        final String source = configured ? "threading.yml" : "threading.yml default";
        switch (mode) {
            case "serial" -> owner.setParallel(false, source);
            case "parallel" -> owner.setParallel(true, source);
            default -> {
                if (!mode.equals("auto")) {
                    LOGGER.warn("Unknown mode '{}' for {} in threading.yml, using 'auto'", mode, owner);
                }
                owner.setParallel(declared, declared ? declaration : "not declared");
            }
        }
    }

    static volatile long statsSince = System.nanoTime();

    public static void load() {
        final YamlConfiguration loaded = new YamlConfiguration();
        loaded.options().pathSeparator('\u0000');
        try {
            if (FILE.isFile()) {
                loaded.load(FILE);
            } else {
                loaded.set("default", "auto");
                loaded.createSection("plugins");
                loaded.createSection("mods");
                loaded.setComments("default", List.of(
                    "auto: region 지원을 선언한 플러그인과 모드만 여러 region 에서 동시에 실행하고 나머지는 한 번에 하나씩 실행",
                    "serial: 항상 한 번에 하나씩 실행, parallel: 항상 동시에 실행"
                ));
                loaded.setComments("plugins", List.of("플러그인 이름: auto, serial, parallel"));
                loaded.setComments("mods", List.of("모드 id: auto, serial, parallel"));
                loaded.save(FILE);
            }
        } catch (final Exception ex) {
            LOGGER.error("Could not load {}, using the defaults", FILE, ex);
            return;
        }
        config = loaded;
        for (final Plugin plugin : org.bukkit.Bukkit.getServer() == null || org.bukkit.Bukkit.getPluginManager() == null
            ? new Plugin[0] : org.bukkit.Bukkit.getPluginManager().getPlugins()) {
            classify(of(plugin), plugin.getPluginMeta().isFoliaSupported(), "folia-supported");
        }
        if (ModList.get() != null) {
            for (final IModInfo info : ModList.get().getMods()) {
                final GateOwner owner = MODS.get(info.getModId());
                if (owner != null) {
                    classify(owner, Boolean.TRUE.equals(info.getModProperties().get(MOD_PROPERTY)), MOD_PROPERTY);
                }
            }
        }
    }

    /** All plugins and mods that have been seen, the ones that use the gate most first. */
    public static List<GateOwner> all() {
        final Collection<GateOwner> all = new java.util.ArrayList<>(PLUGINS.values());
        all.addAll(MODS.values());
        return all.stream().sorted(Comparator.comparingLong((GateOwner owner) -> owner.heldNanos.sum()).reversed().thenComparing(o -> o.id)).toList();
    }

    public static @Nullable GateOwner calling() {
        return caller();
    }

    /** The plugin or mod whose code is closest to the top of the current stack. */
    static @Nullable GateOwner caller() {
        return StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE).walk(frames -> frames.map(frame -> {
            final GateOwner owner = of(frame.getDeclaringClass());
            if (owner != GateOwner.PLATFORM) {
                return owner;
            }
            final Matcher matcher = MIXIN_HANDLER.matcher(frame.getMethodName());
            final GateOwner mixin = matcher.matches() ? mod(matcher.group(1)) : null;
            return mixin == GateOwner.PLATFORM ? null : mixin;
        }).filter(java.util.Objects::nonNull).findFirst().orElse(null));
    }
}
