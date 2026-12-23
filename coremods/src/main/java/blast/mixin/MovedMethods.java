package blast.mixin;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.neoforged.neoforgespi.transformation.BytecodeProvider;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.LocalVariableNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lets Mixins find the code of Minecraft in methods to which a patch has added parameters. The original method either
 * does not exist any more or only calls the new one, so a Mixin would fail or its code would not run for all callers.
 *
 * <p>{@code bench/compat/MovedMethods.java} generates the list of these methods.</p>
 */
final class MovedMethods {

    /** A method of Minecraft whose code is in a method of the same class with other parameters. */
    private record Moved(String owner, String name, String original, String current, boolean first) {}

    /** The method that an injector changes. */
    private record Selected(String prefix, String name, String desc) {}

    private static final Logger LOGGER = LoggerFactory.getLogger("Blast");
    private static final Map<String, List<Moved>> MOVED = load();
    private static final Pattern SELECTOR = Pattern.compile("(L[^;]+;)?([\\w$<>]+)(\\(.*)?");
    private static final Pattern CALL = Pattern.compile("L([^;]+);([\\w$<>]+)(\\(.*)");

    private static final String INJECTION = "Lorg/spongepowered/asm/mixin/injection/";
    private static final String INJECT = INJECTION + "Inject;";
    private static final String MODIFY_ARG = INJECTION + "ModifyArg;";
    private static final String MODIFY_EXPRESSION_VALUE = "Lcom/llamalad7/mixinextras/injector/ModifyExpressionValue;";
    private static final String MODIFY_RETURN_VALUE = "Lcom/llamalad7/mixinextras/injector/ModifyReturnValue;";
    private static final String WRAP_METHOD = "Lcom/llamalad7/mixinextras/injector/wrapmethod/WrapMethod;";
    private static final String OPERATION = "Lcom/llamalad7/mixinextras/injector/wrapoperation/Operation;";
    private static final String CALLBACK = "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";
    private static final String CALLBACK_RETURNABLE = "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;";

    /** Parameters of Minecraft that a patch has removed, and the field that has the value instead. */
    private static final Map<String, FieldInsnNode> REMOVED = Map.of(
        "net/minecraft/server/level/ServerLevel Lnet/minecraft/world/level/storage/ServerLevelData;", new FieldInsnNode(
            Opcodes.GETFIELD, "net/minecraft/server/level/ServerLevel", "serverLevelData", "Lio/papermc/paper/world/saveddata/PaperLevelOverrides;"
        )
    );

    private final Map<String, ClassNode> targets = Collections.synchronizedMap(new HashMap<>());
    private volatile BytecodeProvider bytecode;

    void link(final BytecodeProvider bytecode) {
        this.bytecode = bytecode;
    }

    private static Map<String, List<Moved>> load() {
        final Map<String, List<Moved>> ret = new HashMap<>();
        try (InputStream in = MovedMethods.class.getResourceAsStream("/blast/moved-methods.txt")) {
            final BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                if (!line.isEmpty() && line.charAt(0) != '#') {
                    final String[] parts = line.split(" ");
                    ret.computeIfAbsent(parts[0].replace('/', '.'), key -> new ArrayList<>())
                        .add(new Moved(parts[0], parts[1], parts[2], parts[3], parts[4].equals("first")));
                }
            }
        } catch (final IOException | RuntimeException ex) {
            LOGGER.error("Could not read the list of moved methods, some Mixins will fail", ex);
        }
        return ret;
    }

    /**
     * Changes the injectors of a method of a Mixin.
     *
     * @return the names of the methods of Minecraft that are different now, empty if nothing has been changed
     */
    Set<String> adapt(final ClassNode mixin, final MethodNode handler, final List<String> targets, final List<AnnotationNode> injectors) {
        // the handler can only have one form, and several injectors on it would need the same one
        if (targets.size() != 1 || injectors.size() != 1 || (handler.access & Opcodes.ACC_ABSTRACT) != 0) {
            return Set.of();
        }
        final String target = targets.getFirst();
        final AnnotationNode injector = injectors.getFirst();
        final int index = valueIndex(injector, "method");
        if (index < 0 || !(injector.values.get(index) instanceof List<?> selectors) || selectors.size() != 1) {
            return Set.of(); // with several names, the Mixin already supports other versions
        }
        final Matcher matcher = SELECTOR.matcher(selectors.getFirst().toString());
        if (!matcher.matches()) {
            return Set.of();
        }
        final Selected selected = new Selected(matcher.group(1) == null ? "" : matcher.group(1), matcher.group(2), matcher.group(3));
        final Set<String> changed = new java.util.TreeSet<>();
        String desc = selected.desc;
        final Moved moved = this.find(target, selected, injector.desc, handler);
        if (moved != null && this.move(mixin, handler, injector.desc, moved)) {
            injector.values.set(index, new ArrayList<>(List.of(selected.prefix + selected.name + moved.current)));
            desc = moved.current;
            changed.add(moved.name);
        }
        if (injector.desc.equals(INJECT) || injector.desc.equals(MODIFY_EXPRESSION_VALUE) || injector.desc.equals(MODIFY_ARG)) {
            final Object at = value(injector, "at");
            for (final Object point : at instanceof List<?> list ? list : at == null ? List.of() : List.of(at)) {
                if (point instanceof AnnotationNode annotation) {
                    final String call = this.adaptCall(target, selected.name, desc, injector, annotation);
                    if (call != null) {
                        changed.add(call);
                    }
                }
            }
        }
        return changed;
    }

    private Moved find(final String target, final Selected selected, final String injector, final MethodNode handler) {
        final List<Moved> candidates = MOVED.getOrDefault(target, List.of()).stream().filter(moved -> moved.name.equals(selected.name)).toList();
        if (candidates.isEmpty()) {
            return null;
        }
        Moved found = null;
        if (selected.desc != null) {
            found = candidates.stream().filter(moved -> moved.original.equals(selected.desc)).findFirst().orElse(null);
        } else {
            final String parameters = injector.equals(INJECT) ? targetParameters(handler) : "";
            if (!parameters.isEmpty()) {
                found = candidates.stream().filter(moved -> parameters(moved.original).equals(parameters)).findFirst().orElse(null);
            } else {
                found = candidates.stream().filter(Moved::first).findFirst().orElse(null);
            }
        }
        final ClassNode node = found == null ? null : this.target(target);
        final MethodNode current = node == null ? null : method(node, found.name, found.current);
        final MethodNode original = node == null ? null : method(node, found.name, found.original);
        // the original one is short if it only calls the current one
        return current != null && (original == null || original.instructions.size() < current.instructions.size()) ? found : null;
    }

    /** @return whether the injector can use the current method */
    private boolean move(final ClassNode mixin, final MethodNode handler, final String injector, final Moved moved) {
        final boolean returnChanged = !Type.getReturnType(moved.original).equals(Type.getReturnType(moved.current));
        if (injector.equals(WRAP_METHOD) || injector.equals(MODIFY_RETURN_VALUE) && returnChanged) {
            return false;
        }
        if (!injector.equals(INJECT)) {
            // handlers may take parameters of the method after their own
            return parameters(moved.current).startsWith(parameters(moved.original)) || !mayTakeParameters(handler);
        }
        final String existing = targetParameters(handler);
        if (existing == null || !existing.isEmpty() && !existing.equals(parameters(moved.original))) {
            return false;
        }
        for (final MethodNode method : mixin.methods) {
            for (final AbstractInsnNode insn : method.instructions) {
                if (insn instanceof MethodInsnNode call && call.owner.equals(mixin.name) && call.name.equals(handler.name) && call.desc.equals(handler.desc)) {
                    return false;
                }
            }
        }
        final Type[] before = Type.getArgumentTypes(handler.desc);
        final int count = existing.isEmpty() ? 0 : Type.getArgumentCount(moved.original);
        final Type callback = returnChanged && before[count].getDescriptor().equals(CALLBACK) ? Type.getType(CALLBACK_RETURNABLE) : before[count];
        final List<Type> after = new ArrayList<>();
        final int[] positions = new int[before.length];
        if (count > 0) {
            final Type[] current = Type.getArgumentTypes(moved.current);
            int found = 0;
            for (int i = 0; i < current.length; i++) {
                while (found < count && REMOVED.containsKey(moved.owner + " " + before[found].getDescriptor())) {
                    positions[found++] = -1;
                }
                if (found < count && current[i].equals(before[found])) {
                    positions[found++] = i;
                }
                after.add(current[i]);
            }
            if (found != count) {
                return false;
            }
        }
        for (int i = count; i < before.length; i++) {
            positions[i] = after.size();
            after.add(i == count ? callback : before[i]);
        }
        changeParameters(handler, before, positions, after, moved.owner);
        return true;
    }

    /** Whether a handler that is not a callback may use parameters of the method that it changes. */
    private static boolean mayTakeParameters(final MethodNode handler) {
        final Type[] parameters = Type.getArgumentTypes(handler.desc);
        int own = 1;
        for (int i = 0; i < parameters.length; i++) {
            if (parameters[i].getDescriptor().equals(OPERATION)) {
                own = i + 1;
            }
        }
        for (int i = own; i < parameters.length; i++) {
            if (!isSugar(handler.visibleParameterAnnotations, i) && !isSugar(handler.invisibleParameterAnnotations, i)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSugar(final List<AnnotationNode>[] annotations, final int parameter) {
        return annotations != null && parameter < annotations.length && annotations[parameter] != null
            && annotations[parameter].stream().anyMatch(annotation -> annotation.desc.startsWith("Lcom/llamalad7/mixinextras/sugar/"));
    }

    /** Moves the parameters of the method to other positions. */
    private static void changeParameters(final MethodNode method, final Type[] before, final int[] positions, final List<Type> after, final String owner) {
        final int self = (method.access & Opcodes.ACC_STATIC) != 0 ? 0 : 1;
        final int[] slots = new int[after.size()];
        int size = self;
        for (int i = 0; i < slots.length; i++) {
            slots[i] = size;
            size += after.get(i).getSize();
        }
        int oldSize = self;
        for (final Type type : before) {
            oldSize += type.getSize();
        }
        final int shift = size - oldSize;
        final int[] locals = new int[Math.max(method.maxLocals, oldSize)];
        for (int i = 0; i < locals.length; i++) {
            locals[i] = i < self ? i : i + shift;
        }
        int next = locals.length + shift;
        final InsnList head = new InsnList();
        int slot = self;
        for (int i = 0; i < before.length; i++) {
            if (positions[i] >= 0) {
                locals[slot] = slots[positions[i]];
            } else {
                locals[slot] = next;
                head.add(new VarInsnNode(Opcodes.ALOAD, 0));
                head.add(REMOVED.get(owner + " " + before[i].getDescriptor()).clone(Map.of()));
                head.add(new VarInsnNode(Opcodes.ASTORE, next));
                next += before[i].getSize();
            }
            if (before[i].getSize() == 2) {
                locals[slot + 1] = locals[slot] + 1;
            }
            slot += before[i].getSize();
        }
        for (final AbstractInsnNode insn : method.instructions.toArray()) {
            if (insn instanceof VarInsnNode variable) {
                variable.var = locals[variable.var];
            } else if (insn instanceof IincInsnNode increment) {
                increment.var = locals[increment.var];
            } else if (insn instanceof FrameNode) {
                method.instructions.remove(insn); // computed again when Mixin writes the target
            }
        }
        method.instructions.insert(head);
        if (method.localVariables != null) {
            for (final LocalVariableNode variable : method.localVariables) {
                variable.index = locals[variable.index];
            }
        }
        method.maxLocals = next;
        method.maxStack = Math.max(method.maxStack, 1);
        method.desc = Type.getMethodDescriptor(Type.getReturnType(method.desc), after.toArray(Type[]::new));
        method.signature = null;
        method.parameters = null;
        method.visibleLocalVariableAnnotations = null;
        method.invisibleLocalVariableAnnotations = null;
        method.visibleParameterAnnotations = moveAnnotations(method.visibleParameterAnnotations, positions, after.size());
        method.invisibleParameterAnnotations = moveAnnotations(method.invisibleParameterAnnotations, positions, after.size());
        method.visibleAnnotableParameterCount = 0;
        method.invisibleAnnotableParameterCount = 0;
    }

    private static List<AnnotationNode>[] moveAnnotations(final List<AnnotationNode>[] annotations, final int[] positions, final int size) {
        if (annotations == null || annotations.length != positions.length) {
            return annotations;
        }
        @SuppressWarnings("unchecked")
        final List<AnnotationNode>[] ret = new List[size];
        for (int i = 0; i < positions.length; i++) {
            if (positions[i] >= 0) {
                ret[positions[i]] = annotations[i];
            }
        }
        return ret;
    }

    /**
     * Changes an injection point at a call that now has more parameters.
     *
     * @return the name of the called method if it has been changed
     */
    private String adaptCall(final String target, final String name, final String desc, final AnnotationNode injector, final AnnotationNode at) {
        final int index = valueIndex(at, "target");
        if (!(value(at, "value") instanceof String type) || !type.startsWith("INVOKE") || index < 0) {
            return null;
        }
        final Matcher matcher = CALL.matcher(at.values.get(index).toString());
        final ClassNode node = matcher.matches() ? this.target(target) : null;
        if (node == null) {
            return null;
        }
        final String owner = matcher.group(1);
        final String called = matcher.group(2);
        final String original = matcher.group(3);
        final Set<String> found = new java.util.HashSet<>();
        for (final MethodNode method : node.methods) {
            if (!method.name.equals(name) || desc != null && !method.desc.equals(desc)) {
                continue;
            }
            for (final AbstractInsnNode insn : method.instructions) {
                if (insn instanceof MethodInsnNode call && call.owner.equals(owner) && call.name.equals(called)) {
                    if (call.desc.equals(original)) {
                        return null;
                    }
                    if (Type.getReturnType(call.desc).equals(Type.getReturnType(original)) && positions(original, call.desc) != null) {
                        found.add(call.desc);
                    }
                }
            }
            if (desc == null) {
                break; // Mixin uses the first method with the name
            }
        }
        if (found.size() != 1) {
            return null;
        }
        final String current = found.iterator().next();
        final int argument = valueIndex(injector, "index");
        if (injector.desc.equals(MODIFY_ARG)) {
            if (argument < 0) {
                return null;
            }
            injector.values.set(argument, positions(original, current)[(Integer)injector.values.get(argument)]);
        }
        at.values.set(index, "L" + owner + ";" + called + current);
        return called;
    }

    /** @return where the parameters of the first method are in the second one, null if some are missing */
    private static int[] positions(final String original, final String current) {
        final Type[] before = Type.getArgumentTypes(original);
        final Type[] after = Type.getArgumentTypes(current);
        final int[] ret = new int[before.length];
        int found = 0;
        for (int i = 0; i < after.length && found < before.length; i++) {
            if (after[i].equals(before[found])) {
                ret[found++] = i;
            }
        }
        return found == before.length ? ret : null;
    }

    private ClassNode target(final String name) {
        final BytecodeProvider provider = this.bytecode;
        if (provider == null) {
            return null;
        }
        final ClassNode known = this.targets.get(name);
        if (known != null) {
            return known;
        }
        try {
            final ClassNode ret = new ClassNode();
            new ClassReader(provider.getByteCode(name)).accept(ret, ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG);
            this.targets.put(name, ret);
            return ret;
        } catch (final ClassNotFoundException | RuntimeException ex) {
            LOGGER.warn("Could not read {} to adapt the Mixins for it", name, ex);
            return null;
        }
    }

    private static MethodNode method(final ClassNode node, final String name, final String desc) {
        final Collection<MethodNode> methods = node.methods;
        return methods.stream().filter(method -> method.name.equals(name) && method.desc.equals(desc)).findFirst().orElse(null);
    }

    /** @return the parameters before the callback, null if there is no callback */
    private static String targetParameters(final MethodNode handler) {
        final StringBuilder ret = new StringBuilder();
        for (final Type type : Type.getArgumentTypes(handler.desc)) {
            final String desc = type.getDescriptor();
            if (desc.equals(CALLBACK) || desc.equals(CALLBACK_RETURNABLE)) {
                return ret.toString();
            }
            ret.append(desc);
        }
        return null;
    }

    private static String parameters(final String desc) {
        return desc.substring(1, desc.indexOf(')'));
    }

    private static int valueIndex(final AnnotationNode annotation, final String name) {
        if (annotation.values != null) {
            for (int i = 0; i < annotation.values.size(); i += 2) {
                if (annotation.values.get(i).equals(name)) {
                    return i + 1;
                }
            }
        }
        return -1;
    }

    private static Object value(final AnnotationNode annotation, final String name) {
        final int index = valueIndex(annotation, name);
        return index < 0 ? null : annotation.values.get(index);
    }
}
