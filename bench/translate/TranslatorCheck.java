import blast.launcher.LogTranslator;
import java.io.BufferedReader;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/** Checks the included translations, and measures them with the lines of log files. */
public final class TranslatorCheck {

    private static int failed;

    static void main(final String[] args) throws Exception {
        final LogTranslator korean = new LogTranslator();
        try (BufferedReader reader = Files.newBufferedReader(Path.of(args[0]))) {
            korean.load(reader, args[0]);
        }
        same(List.of(), korean.problems());
        // Every entry has to match its own original: none may be hidden by an earlier entry
        int entries = 0;
        for (final String line : Files.readAllLines(Path.of(args[0]))) {
            if (line.isBlank() || line.startsWith("#")) continue;
            entries++;
            final String[] parts = line.split(" => ", 2);
            final String original = parts[0].replace("{}", "[1 2]").replace("{w}", "x"), result = korean.translate(original);
            final LogTranslator alone = new LogTranslator();
            alone.load(new BufferedReader(new StringReader(line)), "");
            same(alone.translate(original), result);
            if (original.equals(result)) fail(original, "no translation");
        }
        same(entries, korean.size());

        final LogTranslator test = new LogTranslator();
        test.load(new BufferedReader(new StringReader("""
            Hello => 안녕
            {w} joined => {}님 접속
            Gave {w} [{}] to {} => {3}에게 {2} {1}개
            a{}{} => x
            b {} => {} {}
            nothing
            """)), "test");
        same(List.of("test, line 4: there is no text between two placeholders", "test, line 5: the translation has more placeholders than the original", "test, line 6: there is no '=>'"), test.problems());
        same("안녕", test.translate("Hello"));
        same("  안녕 ", test.translate("  Hello "));
        same("Hello!", test.translate("Hello!"));
        same("Bob님 접속", test.translate("Bob joined"));
        same("<Bob> I joined", test.translate("<Bob> I joined"));
        same(" joined", test.translate(" joined"));
        same("Bob에게 Oak {1} 3개", test.translate("Gave 3 [Oak {1}] to Bob"));
        same("\u001B[93mBob님 접속\u001B[0m", test.translate("\u001B[93mBob joined\u001B[0m"));
        same("\u001B[93mBob left\u001B[0m", test.translate("\u001B[93mBob left\u001B[0m"));
        same("안녕\nother\n안녕", test.translate("Hello\nother\nHello"));
        same("", test.translate(""));
        same("\u001B[", test.translate("\u001B["));

        final List<String> lines = new ArrayList<>();
        for (int i = 1; i < args.length; i++) {
            for (final String line : Files.readAllLines(Path.of(args[i]), java.nio.charset.StandardCharsets.UTF_8)) {
                final int end = line.indexOf("]: ");
                if (line.startsWith("[") && end > 0) lines.add(line.substring(end + 3));
            }
        }
        if (!lines.isEmpty()) {
            final TreeSet<String> unknown = new TreeSet<>();
            int translated = 0;
            for (final String line : lines) {
                if (korean.translate(line).equals(line)) unknown.add(line);
                else translated++;
            }
            System.out.println("translated " + translated + " of " + lines.size() + " lines");
            if (Boolean.getBoolean("unknown")) unknown.forEach(System.out::println);
            long blackhole = 0;
            for (int round = 0; round < 6; round++) {
                final long start = System.nanoTime();
                for (int i = 0; i < 200; i++) for (final String line : lines) blackhole += korean.translate(line).length();
                if (round == 5) System.out.printf("%.0f ns for each line (%d)%n", (System.nanoTime() - start) / 200.0 / lines.size(), blackhole & 1);
            }
            final String longest = "x joined ".repeat(110);
            final long start = System.nanoTime();
            for (int i = 0; i < 10000; i++) blackhole += korean.translate(longest).length();
            System.out.printf("%.0f ns for a line of %d letters (%d)%n", (System.nanoTime() - start) / 10000.0, longest.length(), blackhole & 1);
        }
        System.out.println(entries + " translations, failed " + failed);
        System.exit(failed == 0 ? 0 : 1);
    }

    private static void same(final Object expected, final Object actual) {
        if (!expected.equals(actual)) fail(expected, actual);
    }

    private static void fail(final Object expected, final Object actual) {
        failed++;
        System.out.println("FAIL expected <" + expected + "> but was <" + actual + ">");
    }
}
