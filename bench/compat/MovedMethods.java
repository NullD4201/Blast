import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.jar.JarFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Compares Minecraft of NeoForge with Minecraft of Blast and lists the methods whose code is now in a method with other
 * parameters. {@code blast.mixin.MovedMethods} uses the list, so run this again after a patch has changed parameters.
 *
 * <p>Also lists the methods that a mod may override although Minecraft of Blast calls another one instead, for
 * {@code blast.compat.VanillaOverrides}.</p>
 *
 * <p>Usage: {@code java -cp asm.jar;asm-tree.jar MovedMethods.java neoforge.jar blast.jar moved-methods.txt overridden-methods.txt}</p>
 */
public final class MovedMethods {

    /** The server calls the original method for players, and the new one for other entities. */
    private static final String NOT_MOVED = "net/minecraft/world/entity/ai/goal/TemptGoal navigateTowards";

    /** The new method is also called for targets that are not entities. */
    private static final List<String> NOT_OVERRIDDEN = List.of(
        "net/minecraft/world/entity/ai/navigation/GroundPathNavigation createPath(Lnet/minecraft/world/entity/Entity;I)Lnet/minecraft/world/level/pathfinder/Path;",
        "net/minecraft/world/entity/ai/navigation/PathNavigation createPath(Lnet/minecraft/world/entity/Entity;I)Lnet/minecraft/world/level/pathfinder/Path;"
    );

    public static void main(final String[] args) throws IOException {
        final Map<String, ClassNode> original = read(args[0]);
        final Map<String, ClassNode> patched = read(args[1]);
        final List<String> lines = new ArrayList<>();
        lines.add("# class, method, original descriptor, current descriptor, whether Mixins find the original one by the name");
        for (final ClassNode before : original.values()) {
            final ClassNode after = patched.get(before.name);
            if (after == null || before.name.matches(".*\\$\\d.*")) {
                continue; // anonymous classes are numbered differently
            }
            for (final MethodNode method : before.methods) {
                if ((method.access & (Opcodes.ACC_SYNTHETIC | Opcodes.ACC_ABSTRACT)) != 0 || method.name.equals("<clinit>")
                    || NOT_MOVED.equals(before.name + " " + method.name)) {
                    continue;
                }
                final MethodNode moved = find(before, after, method);
                if (moved != null) {
                    final MethodNode first = before.methods.stream().filter(other -> other.name.equals(method.name)).findFirst().orElseThrow();
                    lines.add(String.join(" ", before.name, method.name, method.desc, moved.desc, first == method ? "first" : "-"));
                }
            }
        }
        Files.writeString(Path.of(args[2]), String.join("\n", lines) + "\n");
        System.out.println(lines.size() - 1 + " methods");
        overridden(original, patched, Path.of(args[3]));
    }

    private static void overridden(final Map<String, ClassNode> original, final Map<String, ClassNode> patched, final Path file) throws IOException {
        final Map<String, String> found = new TreeMap<>();
        final Map<String, String> claimed = new TreeMap<>();
        for (final ClassNode before : original.values()) {
            final ClassNode after = patched.get(before.name);
            if (after == null || (before.access & Opcodes.ACC_FINAL) != 0 || before.name.matches(".*\\$\\d.*")) {
                continue;
            }
            // several methods may end in the same one, which then belongs to the one with the most parameters
            final List<MethodNode> methods = before.methods.stream().filter(MovedMethods::isOverridable)
                .sorted(Comparator.comparingInt((MethodNode method) -> Type.getArgumentCount(method.desc)).reversed()).toList();
            for (final MethodNode method : methods) {
                if (NOT_OVERRIDDEN.contains(before.name + " " + method.name + method.desc)) {
                    continue;
                }
                final MethodNode called = called(before, after, method).reversed().stream()
                    .filter(other -> claimed.putIfAbsent(before.name + " " + other.name + other.desc, method.desc) == null).findFirst().orElse(null);
                if (called == null) {
                    continue;
                }
                if (!isOverridable(called)) {
                    System.out.println("cannot be overridden: " + before.name + " " + called.name + called.desc);
                } else {
                    found.put(before.name + " " + method.name + " " + method.desc, called.desc);
                }
            }
        }
        final List<String> lines = new ArrayList<>();
        lines.add("# class, method, descriptor that mods override, descriptor that the server calls");
        found.forEach((key, desc) -> {
            final String[] parts = key.split(" ", 2);
            // subclasses are found through the class that declares the method
            if (ancestors(patched, parts[0]).stream().noneMatch(parent -> desc.equals(found.get(parent + " " + parts[1])))) {
                lines.add(key + " " + desc);
            }
        });
        Files.writeString(file, String.join("\n", lines) + "\n");
        System.out.println(lines.size() - 1 + " overridable methods");
        // the same mistake in the patches
        for (final ClassNode node : patched.values()) {
            for (final MethodNode method : node.methods) {
                for (final String parent : ancestors(patched, node.name)) {
                    final String desc = found.get(parent + " " + method.name + " " + method.desc);
                    if (desc != null && !found.containsKey(node.name + " " + method.name + " " + method.desc) && method(node, method.name, desc) == null) {
                        System.out.println("is not called: " + node.name + " " + method.name + method.desc);
                        break;
                    }
                }
            }
        }
    }

    private static boolean isOverridable(final MethodNode method) {
        return (method.access & (Opcodes.ACC_STATIC | Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL | Opcodes.ACC_SYNTHETIC)) == 0
            && (method.access & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED)) != 0 && !method.name.startsWith("<");
    }

    private static List<String> ancestors(final Map<String, ClassNode> classes, final String name) {
        final List<String> ret = new ArrayList<>();
        final ClassNode node = classes.get(name);
        if (node != null) {
            final List<String> parents = new ArrayList<>(node.interfaces);
            parents.add(node.superName);
            for (final String parent : parents) {
                ret.add(parent);
                ret.addAll(ancestors(classes, parent));
            }
        }
        return ret;
    }

    /** The new methods that the server calls instead of the original one, empty if they still call the original one. */
    private static List<MethodNode> called(final ClassNode before, final ClassNode after, final MethodNode method) {
        final List<MethodNode> candidates = after.methods.stream()
            .filter(other -> other.name.equals(method.name) && (other.access & Opcodes.ACC_SYNTHETIC) == 0 && method(before, other.name, other.desc) == null && accepts(method, other)).toList();
        MethodNode code = method(after, method.name, method.desc);
        if (code == null) {
            code = candidates.stream().max(Comparator.comparingInt(other -> other.instructions.size())).orElse(null);
            return code == null || calls(code, method) ? List.of() : List.of(code);
        }
        final List<MethodNode> ret = new ArrayList<>();
        for (int depth = 0; depth < 4; depth++) {
            final MethodNode current = code;
            final MethodNode next = candidates.stream().filter(other -> other != current && calls(current, other)).findFirst().orElse(null);
            if (next == null || calls(next, method)) {
                return next == null ? ret : List.of();
            }
            ret.add(next);
            code = next;
        }
        return ret;
    }

    private static boolean calls(final MethodNode method, final MethodNode other) {
        for (final AbstractInsnNode insn : method.instructions) {
            if (insn instanceof MethodInsnNode call && call.getOpcode() != Opcodes.INVOKESPECIAL && call.name.equals(other.name) && call.desc.equals(other.desc)) {
                return true;
            }
        }
        return false;
    }

    private static MethodNode find(final ClassNode before, final ClassNode after, final MethodNode method) {
        final MethodNode same = method(after, method.name, method.desc);
        if (same == null) {
            return after.methods.stream()
                .filter(other -> isNew(before, other) && other.name.equals(method.name) && accepts(method, other))
                .max(Comparator.comparingInt(other -> other.instructions.size())).orElse(null);
        }
        MethodNode code = same;
        // the original method may only call the one with the code, possibly through another one
        for (int depth = 0; depth < 4; depth++) {
            final MethodNode next = forwarded(before, after, code);
            if (next == null || !returnsSame(method, next) || (method.access & Opcodes.ACC_STATIC) != (next.access & Opcodes.ACC_STATIC)) {
                break;
            }
            code = next;
        }
        return code != same && method.instructions.size() > same.instructions.size() ? code : null;
    }

    private static MethodNode forwarded(final ClassNode before, final ClassNode after, final MethodNode method) {
        for (final AbstractInsnNode insn : method.instructions) {
            if (insn instanceof MethodInsnNode call && call.owner.equals(after.name) && call.name.equals(method.name) && !call.desc.equals(method.desc)) {
                final MethodNode target = method(after, call.name, call.desc);
                return target != null && isNew(before, target) && target.instructions.size() > method.instructions.size() ? target : null;
            }
        }
        return null;
    }

    private static boolean isNew(final ClassNode before, final MethodNode method) {
        return (method.access & (Opcodes.ACC_SYNTHETIC | Opcodes.ACC_ABSTRACT)) == 0 && method(before, method.name, method.desc) == null;
    }

    /** Callbacks of methods that returned nothing also work in methods that return something. */
    private static boolean returnsSame(final MethodNode before, final MethodNode after) {
        final Type type = Type.getReturnType(before.desc);
        return type == Type.VOID_TYPE || type.equals(Type.getReturnType(after.desc));
    }

    private static boolean accepts(final MethodNode before, final MethodNode after) {
        if ((before.access & Opcodes.ACC_STATIC) != (after.access & Opcodes.ACC_STATIC) || !returnsSame(before, after)) {
            return false;
        }
        final Type[] wanted = Type.getArgumentTypes(before.desc);
        int found = 0;
        for (final Type type : Type.getArgumentTypes(after.desc)) {
            if (found < wanted.length && type.equals(wanted[found])) {
                found++;
            }
        }
        return found == wanted.length;
    }

    private static MethodNode method(final ClassNode node, final String name, final String desc) {
        return node.methods.stream().filter(method -> method.name.equals(name) && method.desc.equals(desc)).findFirst().orElse(null);
    }

    private static Map<String, ClassNode> read(final String path) throws IOException {
        final Map<String, ClassNode> ret = new TreeMap<>();
        try (JarFile jar = new JarFile(path)) {
            for (final var entry : Collections.list(jar.entries())) {
                if (entry.getName().startsWith("net/minecraft/") && entry.getName().endsWith(".class")) {
                    final ClassNode node = new ClassNode();
                    new ClassReader(jar.getInputStream(entry).readAllBytes()).accept(node, ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG);
                    ret.put(node.name, node);
                }
            }
        }
        return ret;
    }
}
