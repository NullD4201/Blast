package apitest;

import blast.api.BlastApi;
import blast.api.RegionTasks;
import blast.gate.GateOwners;
import io.papermc.paper.plugin.entrypoint.classloader.group.PaperPluginClassLoaderStorage;
import io.papermc.paper.plugin.provider.classloader.PaperClassLoaderStorage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.bukkit.Bukkit;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.InvalidDescriptionException;
import org.bukkit.plugin.InvalidPluginException;
import org.bukkit.plugin.java.JavaPlugin;

import static apitest.Checks.check;
import static apitest.Checks.same;

/** A manager disable closes the loader permanently. Give each such test its own plugin. */
final class ShutdownPlugins {
    interface Body {
        void run(JavaPlugin plugin) throws Exception;
    }

    private final JavaPlugin test;
    private final JavaPlugin template = (JavaPlugin) Bukkit.getPluginManager().getPlugin("ApiSecond");
    private static final AtomicInteger SEQUENCE = new AtomicInteger();

    ShutdownPlugins(final JavaPlugin test) {
        this.test = test;
    }

    private void writePlugin(final Path file, final String name) throws Exception {
        final String main = this.template.getClass().getName();
        final String path = main.replace('.', '/') + ".class";
        final String descriptor = "name: " + name + "\nmain: " + main + "\nversion: 1.0\napi-version: '1.21'\n"
            + "folia-supported: " + GateOwners.of(this.template).parallel() + "\n";
        try (var jar = new JarOutputStream(Files.newOutputStream(file));
             var code = this.template.getResource(path)) {
            check(code != null, "missing ApiSecond class");
            jar.putNextEntry(new JarEntry("plugin.yml"));
            jar.write(descriptor.getBytes(StandardCharsets.UTF_8));
            jar.putNextEntry(new JarEntry(path));
            code.transferTo(jar);
        }
    }

    void run(final Body body) throws Exception {
        final var manager = Bukkit.getPluginManager();
        final var tasks = BlastApi.of(this.test).tasks();
        final String name = "ApiShutdown" + SEQUENCE.incrementAndGet();
        final Path file = Files.createTempFile(Files.createDirectories(this.test.getDataFolder().toPath()), name, ".jar");
        final Listener listener = new Listener() {};
        try {
            this.writePlugin(file, name);
            final JavaPlugin plugin = tasks.callGlobal(() -> {
                try {
                    return (JavaPlugin) manager.loadPlugin(file.toFile());
                } catch (final InvalidPluginException | InvalidDescriptionException ex) {
                    throw new IllegalStateException(ex);
                }
            }).get(15, TimeUnit.SECONDS);
            check(plugin != null, "could not load " + name);
            final AtomicInteger disables = new AtomicInteger();
            manager.registerEvent(PluginDisableEvent.class, listener, EventPriority.MONITOR, (ignored, event) -> {
                if (((PluginDisableEvent) event).getPlugin() == plugin) disables.incrementAndGet();
            }, this.test);
            try {
                tasks.runGlobal(() -> manager.enablePlugin(plugin)).get(15, TimeUnit.SECONDS);
                check(plugin.isEnabled() && manager.getPlugin(name) == plugin, "fixture not enabled");
                same(GateOwners.of(this.template).parallel(), GateOwners.of(plugin).parallel());
                check(plugin.getClass().getClassLoader() != this.template.getClass().getClassLoader(), "shared loader");
                final Set<?> registrations = registrations(BlastApi.of(plugin).tasks());
                body.run(plugin);
                check(!plugin.isEnabled(), "fixture not disabled");
                same(1, disables.get());
                same(0, registrations.size());
                same(0, HandlerList.getRegisteredListeners(plugin).size());
                final var storage = (PaperPluginClassLoaderStorage) PaperClassLoaderStorage.instance();
                check(!storage.getGlobalGroup().getClassLoaders().contains(plugin.getClass().getClassLoader()), "loader still registered");
            } finally {
                if (plugin.isEnabled()) tasks.runGlobal(() -> manager.disablePlugin(plugin)).get(15, TimeUnit.SECONDS);
            }
        } finally {
            HandlerList.unregisterAll(listener);
            Files.deleteIfExists(file);
        }
    }

    static Set<?> registrations(final RegionTasks tasks) throws Exception {
        final var ownerField = tasks.getClass().getDeclaredField("owner");
        ownerField.setAccessible(true);
        final Object owner = ownerField.get(tasks);
        final var registrationsField = owner.getClass().getDeclaredField("registrations");
        registrationsField.setAccessible(true);
        return (Set<?>) registrationsField.get(owner);
    }
}
