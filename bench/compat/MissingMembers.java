import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.jar.JarFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * NeoForge 의 Minecraft 에는 있지만 Blast 에는 없는 메서드와 필드를 찾는다. 모드가 사용하면 NoSuchMethodError 나 NoSuchFieldError 가 발생한다.
 * 익명 클래스, 클라이언트 코드, 컴파일러가 만든 멤버는 제외한다.
 *
 * <p>java -cp (asm;asm-tree) MissingMembers.java (NeoForge 의 Minecraft jar) (Blast 의 Minecraft jar) [private 도 표시: true]</p>
 */
public final class MissingMembers {

    private static final Map<String, ClassNode> CLASSES = new HashMap<>();

    private static ClassNode read(final JarFile jar, final String name) throws Exception {
        final var entry = jar.getJarEntry(name + ".class");
        if (entry == null) {
            return null;
        }
        final ClassNode ret = new ClassNode();
        new ClassReader(jar.getInputStream(entry).readAllBytes()).accept(ret, ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG);
        return ret;
    }

    private static ClassNode blast(final JarFile jar, final String name) throws Exception {
        if (!CLASSES.containsKey(name)) {
            CLASSES.put(name, read(jar, name));
        }
        return CLASSES.get(name);
    }

    /** 상위 클래스와 인터페이스를 포함해 찾는다. */
    private static Integer method(final JarFile jar, final String owner, final MethodNode wanted) throws Exception {
        final ClassNode node = owner == null ? null : blast(jar, owner);
        if (node == null) {
            return null;
        }
        for (final MethodNode method : node.methods) {
            if (method.name.equals(wanted.name) && method.desc.equals(wanted.desc)) {
                return method.access;
            }
        }
        if (wanted.name.equals("<init>")) {
            return null;
        }
        Integer ret = method(jar, node.superName, wanted);
        for (int i = 0; ret == null && i < node.interfaces.size(); ++i) {
            ret = method(jar, node.interfaces.get(i), wanted);
        }
        return ret;
    }

    private static Integer field(final JarFile jar, final String owner, final FieldNode wanted) throws Exception {
        final ClassNode node = owner == null ? null : blast(jar, owner);
        if (node == null) {
            return null;
        }
        for (final FieldNode field : node.fields) {
            if (field.name.equals(wanted.name) && field.desc.equals(wanted.desc)) {
                return field.access;
            }
        }
        Integer ret = field(jar, node.superName, wanted);
        for (int i = 0; ret == null && i < node.interfaces.size(); ++i) {
            ret = field(jar, node.interfaces.get(i), wanted);
        }
        return ret;
    }

    private static String shorten(final String desc) {
        return desc.replaceAll("L(?:[\\w$]+/)*([\\w$]+);", "$1,");
    }

    private static String problem(final int before, final Integer after) {
        if (after == null) {
            return "missing";
        }
        if ((before & Opcodes.ACC_STATIC) != (after & Opcodes.ACC_STATIC)) {
            return "static";
        }
        final int visible = Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED;
        return (before & visible) != 0 && (after & visible) == 0 ? "hidden" : null;
    }

    public static void main(final String[] args) throws Exception {
        final boolean all = args.length > 2 && Boolean.parseBoolean(args[2]);
        final Map<String, List<String>> found = new TreeMap<>();
        int count = 0;
        try (JarFile vanilla = new JarFile(args[0]); JarFile blast = new JarFile(args[1])) {
            for (final var entry : Collections.list(vanilla.entries())) {
                final String name = entry.getName().replace(".class", "");
                if (!entry.getName().endsWith(".class") || !name.startsWith("net/minecraft/") && !name.startsWith("com/mojang/") || name.endsWith("package-info")
                    || name.startsWith("net/minecraft/client/") || name.startsWith("net/minecraft/realms/") || name.startsWith("com/mojang/blaze3d/") || name.startsWith("com/mojang/renderpearl/") || name.startsWith("com/mojang/realmsclient/")
                    || name.matches(".*\\$\\d+.*")) {
                    continue;
                }
                final ClassNode before = read(vanilla, name);
                final ClassNode after = blast(blast, name);
                final List<String> lines = new ArrayList<>();
                if (after == null) {
                    lines.add("class missing");
                } else {
                    for (final MethodNode method : before.methods) {
                        final String problem = problem(method.access, method(blast, name, method));
                        if (problem == null || (method.access & Opcodes.ACC_SYNTHETIC) != 0 || !all && (method.access & Opcodes.ACC_PRIVATE) != 0) {
                            continue;
                        }
                        final List<String> current = after.methods.stream()
                            .filter(other -> other.name.equals(method.name) && (other.access & Opcodes.ACC_SYNTHETIC) == 0).map(other -> shorten(other.desc)).toList();
                        lines.add(problem + ((method.access & Opcodes.ACC_PRIVATE) != 0 ? " private " : " ") + method.name + shorten(method.desc) + "  =>  " + current);
                    }
                    for (final FieldNode field : before.fields) {
                        final String problem = problem(field.access, field(blast, name, field));
                        if (problem == null || (field.access & Opcodes.ACC_SYNTHETIC) != 0 || !all && (field.access & Opcodes.ACC_PRIVATE) != 0) {
                            continue;
                        }
                        lines.add(problem + " field " + field.name + " " + shorten(field.desc) + "  =>  "
                            + after.fields.stream().filter(other -> other.name.equals(field.name)).map(other -> shorten(other.desc)).toList());
                    }
                }
                if (!lines.isEmpty()) {
                    found.put(name, lines);
                    count += lines.size();
                }
            }
        }
        found.forEach((name, lines) -> {
            System.out.println(name);
            lines.forEach(line -> System.out.println("    " + line));
        });
        System.out.println(count + " members in " + found.size() + " classes");
    }
}
