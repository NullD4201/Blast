package blast.launcher;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import net.neoforged.fml.jarcontents.JarContents;
import net.neoforged.fml.loading.moddiscovery.readers.JarModsDotTomlModFileReader;
import net.neoforged.neoforgespi.locating.IModFile;
import net.neoforged.neoforgespi.locating.IModFileReader;
import net.neoforged.neoforgespi.locating.ModFileDiscoveryAttributes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Hides copies of the server's libraries in the jars of mods. FML has one class loader for the server and all mods, in
 * which the packages of mods come before the libraries, so the server would get the version of the mod.
 */
public final class ServerLibraryFilter implements IModFileReader {

    private static final Logger LOGGER = LoggerFactory.getLogger("Blast");
    /** Classes of a package that are looked up, because a version may lack some of them. */
    private static final int SAMPLES = 3;

    @Override
    public IModFile read(final JarContents contents, final ModFileDiscoveryAttributes attributes) {
        final Path path = contents.getPrimaryPath();
        if (contents.containsFile("net/minecraft/server/MinecraftServer.class") || contents.containsFile("net/neoforged/neoforge/common/NeoForgeMod.class")
            || contents.getContentRoots().size() != 1 || !Files.isRegularFile(path)) {
            return null; // the server itself, which contains changed libraries on purpose
        }
        final TreeSet<String> hidden = new TreeSet<>();
        final Map<String, Integer> samples = new HashMap<>();
        contents.visitContent((file, resource) -> {
            final int end = file.lastIndexOf('/');
            // FML selects the version of MixinExtras itself
            if (end < 0 || !file.endsWith(".class") || file.startsWith("META-INF/") || file.startsWith("com/llamalad7/mixinextras/")) {
                return;
            }
            final String directory = file.substring(0, end);
            if (!hidden.contains(directory) && samples.merge(directory, 1, Integer::sum) <= SAMPLES && isServerLibrary(file, path)) {
                hidden.add(directory);
            }
        });
        if (hidden.isEmpty()) {
            return null;
        }
        LOGGER.info("{} contains libraries of the server, which are used instead: {}", path.getFileName(), hidden);
        try {
            final JarContents filtered = JarContents.ofFilteredPaths(List.of(new JarContents.FilteredPath(path,
                file -> !file.endsWith(".class") || !hidden.contains(file.substring(0, Math.max(0, file.lastIndexOf('/')))))));
            final IModFile result = JarModsDotTomlModFileReader.createModFile(filtered, attributes.withReader(this));
            if (result == null) {
                filtered.close(); // a plain library, which is read by another reader
            }
            return result;
        } catch (final IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    /** FML also reads some libraries of the server like mods. Those are not copies. */
    private static boolean isServerLibrary(final String file, final Path jar) {
        final java.net.URL url = ClassLoader.getSystemResource(file);
        return url != null && !url.toString().contains(jar.toFile().toURI().toString());
    }

    @Override
    public int getPriority() {
        return HIGHEST_SYSTEM_PRIORITY + 1;
    }

    @Override
    public String toString() {
        return "mods with libraries of the server";
    }
}
