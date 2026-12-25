package blast.launcher;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Translates lines of the console. Each entry has the form {@code original => translation}.
 *
 * <p>{@code {}} stands for any text and {@code {w}} for text without spaces. The translation uses them in the
 * same order with {@code {}}, or by number with {@code {1}}. An entry has to match the whole line.
 */
public final class LogTranslator {

    private static final int MAX_LENGTH = 4000;
    private static final String SEPARATOR = " => ";
    private static final String TEMPLATE = """
        # Translations for the console. They are used when console.translate is true in blast.yml,
        # and come before the translations that Blast includes. Restart the server to apply changes.
        #
        # original => translation
        #   {}   any text
        #   {w}  text without spaces, such as a player name
        #   {1}  in the translation: the first text of the original, to change the order
        #
        # Example:
        # [MyPlugin] Loaded {} homes for {w} => [MyPlugin] {2}: 집 {1}개를 불러왔습니다.
        """;

    /** Null while the console is not translated. */
    private static volatile LogTranslator active;

    private final Map<String, String> exact = new HashMap<>();
    /** By the first word of the original, or by an empty text if that word contains a placeholder. */
    private final Map<String, List<Entry>> entries = new HashMap<>();
    private final List<String> problems = new ArrayList<>();
    private int size;

    private record Entry(int order, String[] literals, boolean[] word, String[] output, int[] arguments) {
    }

    /** Loads the translations of the user and the included ones for the language. */
    public static void enable(final String language, final Path userFile) {
        final LogTranslator translator = new LogTranslator();
        try {
            if (Files.notExists(userFile)) {
                Files.createDirectories(userFile.toAbsolutePath().getParent());
                Files.writeString(userFile, TEMPLATE);
            }
            try (BufferedReader reader = Files.newBufferedReader(userFile)) {
                translator.load(reader, userFile.toString());
            }
        } catch (final IOException ex) {
            System.err.println("Could not read " + userFile + ": " + ex);
        }
        final String included = "lang/console_" + language + ".txt";
        try (InputStream in = LogTranslator.class.getClassLoader().getResourceAsStream(included)) {
            if (in != null) {
                translator.load(new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)), included);
            }
        } catch (final IOException ex) {
            System.err.println("Could not read " + included + ": " + ex);
        }
        translator.problems.forEach(System.err::println);
        active = translator;
    }

    /** The message as it is shown in the console. */
    public static String translateMessage(final String message) {
        final LogTranslator translator = active;
        return translator == null || message == null ? message : translator.translate(message);
    }

    public void load(final BufferedReader reader, final String source) throws IOException {
        int number = 0;
        for (String line; (line = reader.readLine()) != null; ) {
            number++;
            if (number == 1 && line.startsWith("\uFEFF")) {
                line = line.substring(1);
            }
            line = line.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            final int split = line.indexOf(SEPARATOR);
            final String problem = split <= 0 ? "there is no '=>'" : this.add(line.substring(0, split).strip(), line.substring(split + SEPARATOR.length()).strip());
            if (problem != null) {
                this.problems.add(source + ", line " + number + ": " + problem);
            }
        }
    }

    public List<String> problems() {
        return this.problems;
    }

    public int size() {
        return this.size;
    }

    private String add(final String original, final String translation) {
        final List<String> literals = new ArrayList<>();
        final List<Boolean> word = new ArrayList<>();
        int from = 0;
        for (int i = 0; i < original.length(); ) {
            final int length = original.startsWith("{}", i) ? 2 : original.startsWith("{w}", i) ? 3 : 0;
            if (length == 0) {
                i++;
                continue;
            }
            if (i == from && i > 0) {
                return "there is no text between two placeholders";
            }
            literals.add(original.substring(from, i));
            word.add(length == 3);
            from = i += length;
        }
        literals.add(original.substring(from));

        final List<String> output = new ArrayList<>();
        final List<Integer> arguments = new ArrayList<>();
        final StringBuilder text = new StringBuilder();
        int next = 0;
        for (int i = 0; i < translation.length(); ) {
            int argument = -1;
            int length = 0;
            if (translation.startsWith("{}", i)) {
                argument = next++;
                length = 2;
            } else if (i + 2 < translation.length() && translation.charAt(i) == '{' && translation.charAt(i + 1) >= '1' && translation.charAt(i + 1) <= '9' && translation.charAt(i + 2) == '}') {
                argument = translation.charAt(i + 1) - '1';
                length = 3;
            }
            if (length == 0) {
                text.append(translation.charAt(i++));
                continue;
            }
            if (argument >= word.size()) {
                return "the translation has more placeholders than the original";
            }
            output.add(text.toString());
            text.setLength(0);
            arguments.add(argument);
            i += length;
        }
        output.add(text.toString());

        if (word.isEmpty()) {
            if (this.exact.putIfAbsent(original, translation) == null) {
                this.size++;
            }
            return null;
        }
        final boolean[] words = new boolean[word.size()];
        for (int i = 0; i < words.length; i++) {
            words[i] = word.get(i);
        }
        final int space = literals.getFirst().indexOf(' ');
        this.entries.computeIfAbsent(space < 0 ? "" : original.substring(0, space), key -> new ArrayList<>())
            .add(new Entry(this.size++, literals.toArray(String[]::new), words, output.toArray(String[]::new), arguments.stream().mapToInt(Integer::intValue).toArray()));
        return null;
    }

    public String translate(final String message) {
        if (message.indexOf('\n') < 0) {
            return this.translateLine(message);
        }
        final StringBuilder result = new StringBuilder(message.length() + 32);
        int from = 0;
        while (true) {
            final int end = message.indexOf('\n', from);
            result.append(this.translateLine(message.substring(from, end < 0 ? message.length() : end)));
            if (end < 0) {
                return result.toString();
            }
            result.append('\n');
            from = end + 1;
        }
    }

    private String translateLine(final String line) {
        if (line.length() > MAX_LENGTH) {
            return line;
        }
        // Colors and spaces around the text are kept
        int start = 0;
        for (int next; (next = skip(line, start)) != start; ) {
            start = next;
        }
        if (start == line.length()) {
            return line;
        }
        String text = line.substring(start);
        final boolean colored = text.indexOf('\u001B') >= 0;
        if (colored) {
            text = withoutColors(text);
        }
        final String stripped = text.stripTrailing();
        final String translated = this.find(stripped);
        if (translated == null) {
            return line;
        }
        return line.substring(0, start) + translated + text.substring(stripped.length()) + (colored ? "\u001B[0m" : "");
    }

    private static int skip(final String line, final int from) {
        if (from >= line.length()) {
            return from;
        }
        return Character.isWhitespace(line.charAt(from)) ? from + 1 : endOfColor(line, from);
    }

    private static int endOfColor(final String line, final int from) {
        if (!line.startsWith("\u001B[", from)) {
            return from;
        }
        int end = from + 2;
        while (end < line.length() && (line.charAt(end) == ';' || line.charAt(end) >= '0' && line.charAt(end) <= '9')) {
            end++;
        }
        return end < line.length() && line.charAt(end) == 'm' ? end + 1 : from;
    }

    private static String withoutColors(final String text) {
        final StringBuilder result = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); ) {
            final int end = endOfColor(text, i);
            if (end == i) {
                result.append(text.charAt(i++));
            } else {
                i = end;
            }
        }
        return result.toString();
    }

    private String find(final String text) {
        final String known = this.exact.get(text);
        if (known != null) {
            return known;
        }
        final int space = text.indexOf(' ');
        final Match first = space < 0 ? null : match(this.entries.get(text.substring(0, space)), text);
        final Match second = match(this.entries.get(""), text);
        final Match best = first == null || second != null && second.entry.order < first.entry.order ? second : first;
        if (best == null) {
            return null;
        }
        final StringBuilder result = new StringBuilder(text.length() + 16);
        final Entry entry = best.entry;
        for (int i = 0; i < entry.arguments.length; i++) {
            result.append(entry.output[i]).append(best.values[entry.arguments[i]]);
        }
        return result.append(entry.output[entry.arguments.length]).toString();
    }

    private record Match(Entry entry, String[] values) {
    }

    private static Match match(final List<Entry> entries, final String text) {
        if (entries != null) {
            for (final Entry entry : entries) {
                final String[] values = values(entry, text);
                if (values != null) {
                    return new Match(entry, values);
                }
            }
        }
        return null;
    }

    private static String[] values(final Entry entry, final String text) {
        final String[] literals = entry.literals;
        final int last = literals.length - 1;
        if (!text.startsWith(literals[0]) || !text.endsWith(literals[last])) {
            return null;
        }
        final String[] values = new String[last];
        int from = literals[0].length();
        for (int i = 1; i <= last; i++) {
            final int end = i == last ? text.length() - literals[last].length() : text.indexOf(literals[i], from + 1);
            if (end <= from) {
                return null;
            }
            values[i - 1] = text.substring(from, end);
            if (entry.word[i - 1] && values[i - 1].indexOf(' ') >= 0) {
                return null;
            }
            from = end + literals[i].length();
        }
        return values;
    }
}
