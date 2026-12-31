import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.jar.JarFile;
import java.util.spi.ToolProvider;

/** Compare the published surface without loading Paper, NeoForge or their dependencies. */
public final class CheckBlastApi {
    static List<String> signatures(Path jar) throws Exception {
        var args = new ArrayList<>(List.of("-protected", "-constants", "-s", "-classpath", jar.toString()));
        try (var archive = new JarFile(jar.toFile())) {
            archive.stream().map(e -> e.getName()).filter(n -> n.endsWith(".class"))
                .map(n -> n.substring(0, n.length() - 6).replace('/', '.')).sorted().forEach(args::add);
        }
        var buffer = new StringWriter();
        var status = ToolProvider.findFirst("javap").orElseThrow().run(
            new PrintWriter(buffer), new PrintWriter(System.err, true), args.toArray(String[]::new));
        if (status != 0) throw new IllegalStateException("javap failed for " + jar);
        // Ignore source paths and declaration order. Keep JVM descriptors, including bridge methods.
        var result = new TreeSet<String>();
        String owner = null, member = null;
        for (String line : buffer.toString().lines().toList()) {
            String value = line.strip();
            if (value.endsWith("{")) {
                if (!value.startsWith("public ") && !value.startsWith("protected ")) {
                    owner = null;
                    member = null;
                    continue;
                }
                owner = value.substring(0, value.length() - 1).strip();
                member = null;
                result.add(owner);
            } else if (owner != null && (value.startsWith("public ") || value.startsWith("protected "))) {
                member = value;
            } else if (member != null && value.startsWith("descriptor:")) {
                result.add(owner + " :: " + member + " " + value);
                member = null;
            }
        }
        if (result.isEmpty()) throw new IllegalStateException("Empty API: " + jar);
        return List.copyOf(result);
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) throw new IllegalArgumentException("baseline directory and API jars required");
        for (int i = 1; i < args.length; i++) {
            Path jar = Path.of(args[i]);
            Path baseline = Path.of(args[0], jar.getFileName() + ".api");
            var actual = signatures(jar);
            if (Boolean.getBoolean("blast.printApi")) {
                actual.forEach(System.out::println);
                continue;
            }
            var expected = Files.readAllLines(baseline);
            if (!expected.equals(actual)) {
                expected.stream().filter(s -> !actual.contains(s)).forEach(s -> System.err.println("- " + s));
                actual.stream().filter(s -> !expected.contains(s)).forEach(s -> System.err.println("+ " + s));
                throw new IllegalStateException("Published API changed: " + baseline);
            }
            System.out.println("API OK " + baseline + " (" + actual.size() + " signatures)");
        }
    }
}
