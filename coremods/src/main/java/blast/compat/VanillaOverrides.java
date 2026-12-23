package blast.compat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.neoforged.neoforgespi.transformation.BytecodeProvider;
import net.neoforged.neoforgespi.transformation.ClassProcessor;
import net.neoforged.neoforgespi.transformation.ClassProcessorIds;
import net.neoforged.neoforgespi.transformation.ProcessorName;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Makes the server call methods that mods override. Patches have added parameters to many methods of Minecraft, and the
 * server calls the method with the added parameters. A mod is compiled against the original method, so its code would be
 * skipped without any error.
 *
 * <p>The class of the mod also overrides the added method then, which calls the one of the mod. When the mod calls the
 * method of the superclass, the added one is called with the arguments that the server had given.
 * {@code bench/compat/MovedMethods.java} generates the list of these methods.</p>
 */
public final class VanillaOverrides implements ClassProcessor {

    /** A method that mods override, and the one that the server calls. */
    private record Entry(int id, String owner, String name, String original, String added) {

        String key() {
            return this.name + this.original;
        }
    }

    /** The part of a class that is needed to find the overridden methods. */
    private record Info(String superName, List<String> interfaces, Map<String, Integer> methods) {}

    private static final Logger LOGGER = LoggerFactory.getLogger("Blast");
    private static final String RUNTIME = "blast/compat/Overrides";
    private static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final int FIELD_REFERENCE = 9; // in the constant pool
    private static final String SUPER = "blast$super$";

    private static final Map<String, List<Entry>> ENTRIES = load();
    private static final Set<String> NAMES = names();

    /** Fields of {@code Level} that every region has now. */
    private static final Map<String, String> REGION_FIELDS = Map.of(
        "captureBlockSnapshots", "Z", "restoringBlockSnapshots", "Z", "capturedBlockSnapshots", "Ljava/util/ArrayList;"
    );
    private static final Set<String> LEVELS = Set.of("net/minecraft/world/level/Level", "net/minecraft/server/level/ServerLevel");

    /** Code of the server, which already uses the added methods. */
    private static final List<String> SERVER = List.of(
        "net.minecraft.", "com.mojang.", "blast.", "org.bukkit.", "org.spigotmc.", "org.purpurmc.", "io.papermc.", "com.destroystokyo.", "ca.spottedleaf.", "me.lucko.", "net.kyori."
    );

    private final Map<String, Info> classes = new ConcurrentHashMap<>();
    private final Map<String, Boolean> selected = new ConcurrentHashMap<>();
    private volatile BytecodeProvider bytecode;

    private static Map<String, List<Entry>> load() {
        final Map<String, List<Entry>> ret = new HashMap<>();
        try (InputStream in = VanillaOverrides.class.getResourceAsStream("/blast/overridden-methods.txt")) {
            final BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            int id = 0;
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                if (!line.isEmpty() && line.charAt(0) != '#') {
                    final String[] parts = line.split(" ");
                    final Entry entry = new Entry(id++, parts[0], parts[1], parts[2], parts[3]);
                    ret.computeIfAbsent(entry.key(), key -> new ArrayList<>()).add(entry);
                }
            }
        } catch (final IOException | RuntimeException ex) {
            LOGGER.error("Could not read the list of overridden methods, some code of mods will not run", ex);
        }
        return ret;
    }

    private static Set<String> names() {
        final Set<String> ret = new java.util.HashSet<>();
        ENTRIES.values().forEach(entries -> entries.forEach(entry -> ret.add(entry.name)));
        return ret;
    }

    @Override
    public ProcessorName name() {
        return new ProcessorName("blast", "vanilla_overrides");
    }

    @Override
    public Set<ProcessorName> runsBefore() {
        return Set.of(ClassProcessorIds.MIXIN);
    }

    @Override
    public Set<ProcessorName> runsAfter() {
        return Set.of();
    }

    @Override
    public OrderingHint orderingHint() {
        return OrderingHint.EARLY;
    }

    @Override
    public void link(final LinkContext context) {
        this.bytecode = context.bytecodeProvider();
    }

    @Override
    public boolean handlesClass(final SelectionContext context) {
        if (context.empty()) {
            return false;
        }
        final String name = context.type().getClassName();
        return SERVER.stream().noneMatch(name::startsWith) && this.selected.computeIfAbsent(name, this::isSelected);
    }

    /** NeoForge reports processors that select many classes, and each selected class is parsed again. */
    private boolean isSelected(final String name) {
        final ClassReader reader;
        try {
            reader = new ClassReader(this.bytecode.getByteCode(name));
        } catch (final ClassNotFoundException | RuntimeException ex) {
            return true; // generated by another processor
        }
        final char[] buffer = new char[reader.getMaxStringLength()];
        for (int i = 1; i < reader.getItemCount(); ++i) {
            final int item = reader.getItem(i);
            if (item != 0 && reader.readByte(item - 1) == FIELD_REFERENCE
                && REGION_FIELDS.containsKey(reader.readUTF8(reader.getItem(reader.readUnsignedShort(item + 2)), buffer))) {
                return true;
            }
        }
        final List<Entry> declared = new ArrayList<>();
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(final int access, final String name, final String desc, final String signature, final String[] exceptions) {
                declared.addAll(ENTRIES.getOrDefault(name + desc, List.of()));
                return null;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        if (declared.isEmpty()) {
            return false;
        }
        final List<String> ancestors = this.ancestors(reader.getSuperName(), List.of(reader.getInterfaces()));
        return declared.stream().anyMatch(entry -> ancestors.contains(entry.owner));
    }

    @Override
    public ComputeFlags processClass(final TransformationContext context) {
        final ClassNode node = context.node();
        if (node.invisibleAnnotations != null) {
            for (final AnnotationNode annotation : node.invisibleAnnotations) {
                if (annotation.desc.equals(MIXIN)) {
                    return ComputeFlags.NO_REWRITE; // its methods become part of Minecraft
                }
            }
        }
        boolean changed = redirectFields(node);
        if ((node.access & Opcodes.ACC_INTERFACE) == 0) {
            for (final MethodNode method : List.copyOf(node.methods)) {
                final List<Entry> entries = (method.access & (Opcodes.ACC_STATIC | Opcodes.ACC_PRIVATE | Opcodes.ACC_ABSTRACT)) != 0
                    ? null : ENTRIES.get(method.name + method.desc);
                if (entries != null) {
                    final Entry entry = this.find(node, entries);
                    if (entry != null) {
                        this.override(node, entry);
                        LOGGER.debug("{} overrides {}{}, which is called through {}", node.name, entry.name, entry.original, entry.added);
                        changed = true;
                    }
                }
            }
        }
        return changed ? ComputeFlags.COMPUTE_MAXS : ComputeFlags.NO_REWRITE;
    }

    // ------------------------------------------------------------------ classes

    private Info info(final String name) {
        Info info = this.classes.get(name);
        if (info == null) {
            final Map<String, Integer> methods = new HashMap<>();
            final Info[] ret = {new Info(null, List.of(), methods)};
            try {
                new ClassReader(this.bytecode.getByteCode(name.replace('/', '.'))).accept(new ClassVisitor(Opcodes.ASM9) {
                    @Override
                    public void visit(final int version, final int access, final String name, final String signature, final String superName, final String[] interfaces) {
                        ret[0] = new Info(superName, interfaces == null ? List.of() : List.of(interfaces), methods);
                    }

                    @Override
                    public MethodVisitor visitMethod(final int access, final String name, final String desc, final String signature, final String[] exceptions) {
                        if (NAMES.contains(name)) {
                            methods.put(name + desc, access);
                        }
                        return null;
                    }
                }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            } catch (final ClassNotFoundException | RuntimeException ex) {
                LOGGER.debug("Could not read {}", name, ex); // the JDK, or an optional dependency
            }
            info = ret[0];
            this.classes.put(name, info);
        }
        return info;
    }

    /** All superclasses, the nearest first, and then the interfaces. */
    private List<String> ancestors(final String superName, final List<String> interfaces) {
        final List<String> ret = new ArrayList<>();
        final List<String> open = new ArrayList<>(interfaces);
        for (String name = superName; name != null && !name.equals("java/lang/Object"); ) {
            final Info info = this.info(name);
            ret.add(name);
            open.addAll(info.interfaces);
            name = info.superName;
        }
        for (int i = 0; i < open.size(); ++i) {
            if (!ret.contains(open.get(i))) {
                ret.add(open.get(i));
                open.addAll(this.info(open.get(i)).interfaces);
            }
        }
        return ret;
    }

    /** @return the overridden method, null if it is another one with the same name or if a superclass of the mod handles it */
    private Entry find(final ClassNode node, final List<Entry> entries) {
        final List<String> ancestors = this.ancestors(node.superName, node.interfaces);
        for (final Entry entry : entries) {
            if (!ancestors.contains(entry.owner) || node.methods.stream().anyMatch(method -> method.name.equals(entry.name) && method.desc.equals(entry.added))) {
                continue;
            }
            for (final String ancestor : ancestors) {
                final Map<String, Integer> methods = this.info(ancestor).methods;
                if (!ancestor.startsWith("net/minecraft/") && (methods.containsKey(entry.name + entry.original) || methods.containsKey(entry.name + entry.added))) {
                    return null;
                }
            }
            return entry;
        }
        return null;
    }

    /** @return the access of the method that a call of the superclass finds, -1 if it does not exist or is abstract */
    private int superMethod(final ClassNode node, final String key) {
        for (final String ancestor : this.ancestors(node.superName, node.interfaces)) {
            final Integer access = this.info(ancestor).methods.get(key);
            if (access != null) {
                return (access & Opcodes.ACC_ABSTRACT) != 0 ? -1 : access;
            }
        }
        return -1;
    }

    // ------------------------------------------------------------------ code

    private void override(final ClassNode node, final Entry entry) {
        final Type[] original = Type.getArgumentTypes(entry.original);
        final Type[] added = Type.getArgumentTypes(entry.added);
        final int[] positions = new int[original.length]; // of the original parameters among the added ones
        final List<Integer> additional = new ArrayList<>();
        int found = 0;
        for (int i = 0; i < added.length; ++i) {
            if (found < original.length && added[i].equals(original[found])) {
                positions[found++] = i;
            } else {
                additional.add(i);
            }
        }
        if (found != original.length) {
            LOGGER.error("The parameters of {}.{} do not match: {} and {}", entry.owner, entry.name, entry.original, entry.added);
            return;
        }

        MethodInsnNode call = null; // how the mod calls the superclass
        final String superName = SUPER + entry.name + entry.id;
        for (final MethodNode method : node.methods) {
            for (final AbstractInsnNode insn : method.instructions.toArray()) {
                if (insn instanceof MethodInsnNode invoke && invoke.getOpcode() == Opcodes.INVOKESPECIAL && !invoke.owner.equals(node.name)
                    && invoke.name.equals(entry.name) && invoke.desc.equals(entry.original)) {
                    call = invoke;
                    method.instructions.set(insn, new MethodInsnNode(Opcodes.INVOKESPECIAL, node.name, superName, entry.original, false));
                }
            }
        }
        final boolean superAdded = this.superMethod(node, entry.name + entry.added) != -1;
        if (call != null) {
            node.methods.add(this.superMethod(node, entry, call, superName, superAdded, added, positions, additional));
        }
        node.methods.add(this.addedMethod(node, entry, call, superAdded, original, added, positions, additional));
    }

    /** The method that the server calls. */
    private MethodNode addedMethod(final ClassNode node, final Entry entry, final MethodInsnNode call, final boolean superAdded, final Type[] original, final Type[] added,
                                   final int[] positions, final List<Integer> additional) {
        int access = Opcodes.ACC_PUBLIC;
        for (final String ancestor : this.ancestors(node.superName, node.interfaces)) {
            final Integer declared = this.info(ancestor).methods.get(entry.name + entry.added);
            if (declared != null) {
                access = declared & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED);
                break;
            }
        }
        final MethodNode ret = new MethodNode(access | Opcodes.ACC_SYNTHETIC, entry.name, entry.added, null, null);
        final InsnList code = ret.instructions;
        final int[] slots = slots(added);
        if (call != null && superAdded) {
            final LabelNode mod = new LabelNode();
            self(code, entry.id);
            code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RUNTIME, "passing", "(Ljava/lang/Object;I)Z", false));
            code.add(new JumpInsnNode(Opcodes.IFEQ, mod));
            code.add(new VarInsnNode(Opcodes.ALOAD, 0));
            for (int i = 0; i < added.length; ++i) {
                code.add(new VarInsnNode(added[i].getOpcode(Opcodes.ILOAD), slots[i]));
            }
            code.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, call.owner, entry.name, entry.added, call.itf));
            code.add(new InsnNode(Type.getReturnType(entry.added).getOpcode(Opcodes.IRETURN)));
            code.add(mod);
            code.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
        }
        self(code, entry.id);
        push(code, additional.size());
        code.add(new TypeInsnNode(Opcodes.ANEWARRAY, "java/lang/Object"));
        for (int i = 0; i < additional.size(); ++i) {
            code.add(new InsnNode(Opcodes.DUP));
            push(code, i);
            code.add(new VarInsnNode(added[additional.get(i)].getOpcode(Opcodes.ILOAD), slots[additional.get(i)]));
            box(code, added[additional.get(i)]);
            code.add(new InsnNode(Opcodes.AASTORE));
        }
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RUNTIME, "enter", "(Ljava/lang/Object;I[Ljava/lang/Object;)V", false));

        final LabelNode start = new LabelNode();
        final LabelNode end = new LabelNode();
        final LabelNode failed = new LabelNode();
        code.add(start);
        code.add(new VarInsnNode(Opcodes.ALOAD, 0));
        for (int i = 0; i < original.length; ++i) {
            code.add(new VarInsnNode(original[i].getOpcode(Opcodes.ILOAD), slots[positions[i]]));
        }
        code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, node.name, entry.name, entry.original, false));
        code.add(end);
        final Type before = Type.getReturnType(entry.original);
        final Type after = Type.getReturnType(entry.added);
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RUNTIME, "exit", "()Ljava/lang/Object;", false));
        if (before.equals(after)) {
            code.add(new InsnNode(Opcodes.POP));
        } else { // the original method returns nothing
            final LabelNode missing = new LabelNode();
            code.add(new InsnNode(Opcodes.DUP));
            code.add(new JumpInsnNode(Opcodes.IFNULL, missing));
            unbox(code, after);
            code.add(new InsnNode(after.getOpcode(Opcodes.IRETURN)));
            code.add(missing);
            code.add(new FrameNode(Opcodes.F_SAME1, 0, null, 1, new Object[]{"java/lang/Object"}));
            code.add(new InsnNode(Opcodes.POP));
            result(code, entry, after);
        }
        code.add(new InsnNode(after.getOpcode(Opcodes.IRETURN)));
        code.add(failed);
        code.add(new FrameNode(Opcodes.F_SAME1, 0, null, 1, new Object[]{"java/lang/Throwable"}));
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RUNTIME, "exit", "()Ljava/lang/Object;", false));
        code.add(new InsnNode(Opcodes.POP));
        code.add(new InsnNode(Opcodes.ATHROW));
        ret.tryCatchBlocks.add(new TryCatchBlockNode(start, end, failed, null));
        return ret;
    }

    /** What the added method returns if the mod does not call the superclass. */
    private static void result(final InsnList code, final Entry entry, final Type type) {
        if (type.getDescriptor().equals("Lnet/minecraft/world/InteractionResult;")) {
            code.add(new FieldInsnNode(Opcodes.GETSTATIC, "net/minecraft/world/InteractionResult", "SUCCESS", "Lnet/minecraft/world/InteractionResult$Success;"));
        } else if (entry.name.equals("onHitAsPotion")) {
            code.add(new InsnNode(Opcodes.ICONST_1)); // shows the particles, as in Minecraft
        } else {
            empty(code, type);
        }
    }

    /** Called instead of the original method of the superclass. */
    private MethodNode superMethod(final ClassNode node, final Entry entry, final MethodInsnNode call, final String name, final boolean superAdded, final Type[] added,
                                   final int[] positions, final List<Integer> additional) {
        final MethodNode ret = new MethodNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC, name, entry.original, null, null);
        final InsnList code = ret.instructions;
        final Type[] original = Type.getArgumentTypes(entry.original);
        final int[] slots = slots(original);
        final int local = slots[original.length];
        final Type before = Type.getReturnType(entry.original);
        final boolean superOriginal = this.superMethod(node, entry.name + entry.original) != -1 || VanillaBridges.adds(entry.owner, entry.name, entry.original);
        final LabelNode direct = new LabelNode();
        if (superAdded) {
            self(code, entry.id);
            code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RUNTIME, "arguments", "(Ljava/lang/Object;I)[Ljava/lang/Object;", false));
            code.add(new VarInsnNode(Opcodes.ASTORE, local));
            code.add(new VarInsnNode(Opcodes.ALOAD, local));
            code.add(new JumpInsnNode(Opcodes.IFNULL, direct));
            this.callAdded(code, entry, call, original, added, slots, positions, additional, local);
            code.add(direct);
            code.add(new FrameNode(Opcodes.F_APPEND, 1, new Object[]{"[Ljava/lang/Object;"}, 0, null));
        }
        if (!superOriginal && superAdded) {
            this.callAdded(code, entry, call, original, added, slots, positions, additional, -1);
            return ret;
        }
        final LabelNode start = new LabelNode();
        final LabelNode end = new LabelNode();
        final LabelNode failed = new LabelNode();
        self(code, entry.id);
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RUNTIME, "pass", "(Ljava/lang/Object;I)V", false));
        code.add(start);
        code.add(new VarInsnNode(Opcodes.ALOAD, 0));
        for (int i = 0; i < original.length; ++i) {
            code.add(new VarInsnNode(original[i].getOpcode(Opcodes.ILOAD), slots[i]));
        }
        code.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, call.owner, entry.name, entry.original, call.itf));
        code.add(end);
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RUNTIME, "exit", "()Ljava/lang/Object;", false));
        code.add(new InsnNode(Opcodes.POP));
        code.add(new InsnNode(before.getOpcode(Opcodes.IRETURN)));
        code.add(failed);
        code.add(new FrameNode(Opcodes.F_SAME1, 0, null, 1, new Object[]{"java/lang/Throwable"}));
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RUNTIME, "exit", "()Ljava/lang/Object;", false));
        code.add(new InsnNode(Opcodes.POP));
        code.add(new InsnNode(Opcodes.ATHROW));
        ret.tryCatchBlocks.add(new TryCatchBlockNode(start, end, failed, null));
        return ret;
    }

    /** Calls the added method of the superclass and returns. */
    private void callAdded(final InsnList code, final Entry entry, final MethodInsnNode call, final Type[] original, final Type[] added, final int[] slots,
                           final int[] positions, final List<Integer> additional, final int arguments) {
        code.add(new VarInsnNode(Opcodes.ALOAD, 0));
        int found = 0;
        for (int i = 0; i < added.length; ++i) {
            if (found < original.length && positions[found] == i) {
                code.add(new VarInsnNode(original[found].getOpcode(Opcodes.ILOAD), slots[found]));
                ++found;
            } else if (arguments < 0) {
                empty(code, added[i]);
            } else {
                code.add(new VarInsnNode(Opcodes.ALOAD, arguments));
                push(code, additional.indexOf(i));
                code.add(new InsnNode(Opcodes.AALOAD));
                unbox(code, added[i]);
            }
        }
        code.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, call.owner, entry.name, entry.added, call.itf));
        final Type before = Type.getReturnType(entry.original);
        final Type after = Type.getReturnType(entry.added);
        if (!before.equals(after)) {
            box(code, after);
            code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RUNTIME, "result", "(Ljava/lang/Object;)V", false));
        }
        code.add(new InsnNode(before.getOpcode(Opcodes.IRETURN)));
    }

    /** @return the local variables of the parameters, and the first free one at the end */
    private static int[] slots(final Type[] types) {
        final int[] ret = new int[types.length + 1];
        ret[0] = 1;
        for (int i = 0; i < types.length; ++i) {
            ret[i + 1] = ret[i] + types[i].getSize();
        }
        return ret;
    }

    private static void self(final InsnList code, final int id) {
        code.add(new VarInsnNode(Opcodes.ALOAD, 0));
        push(code, id);
    }

    private static void push(final InsnList code, final int value) {
        code.add(new LdcInsnNode(value));
    }

    private static void empty(final InsnList code, final Type type) {
        code.add(new InsnNode(switch (type.getSort()) {
            case Type.LONG -> Opcodes.LCONST_0;
            case Type.FLOAT -> Opcodes.FCONST_0;
            case Type.DOUBLE -> Opcodes.DCONST_0;
            case Type.OBJECT, Type.ARRAY -> Opcodes.ACONST_NULL;
            default -> Opcodes.ICONST_0;
        }));
    }

    private static String wrapper(final Type type) {
        return switch (type.getSort()) {
            case Type.BOOLEAN -> "java/lang/Boolean";
            case Type.BYTE -> "java/lang/Byte";
            case Type.CHAR -> "java/lang/Character";
            case Type.SHORT -> "java/lang/Short";
            case Type.INT -> "java/lang/Integer";
            case Type.LONG -> "java/lang/Long";
            case Type.FLOAT -> "java/lang/Float";
            case Type.DOUBLE -> "java/lang/Double";
            default -> null;
        };
    }

    private static void box(final InsnList code, final Type type) {
        final String wrapper = wrapper(type);
        if (wrapper != null) {
            code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, wrapper, "valueOf", "(" + type.getDescriptor() + ")L" + wrapper + ";", false));
        }
    }

    private static void unbox(final InsnList code, final Type type) {
        final String wrapper = wrapper(type);
        code.add(new TypeInsnNode(Opcodes.CHECKCAST, wrapper == null ? type.getInternalName() : wrapper));
        if (wrapper != null) {
            code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, wrapper, type.getClassName() + "Value", "()" + type.getDescriptor(), false));
        }
    }

    private static boolean redirectFields(final ClassNode node) {
        boolean ret = false;
        for (final MethodNode method : node.methods) {
            for (final AbstractInsnNode insn : method.instructions.toArray()) {
                if (insn instanceof FieldInsnNode field && LEVELS.contains(field.owner) && field.desc.equals(REGION_FIELDS.get(field.name))) {
                    final String desc = field.getOpcode() == Opcodes.GETFIELD
                        ? "(Lnet/minecraft/world/level/Level;)" + field.desc : "(Lnet/minecraft/world/level/Level;" + field.desc + ")V";
                    method.instructions.set(insn, new MethodInsnNode(Opcodes.INVOKESTATIC, RUNTIME, field.name, desc, false));
                    ret = true;
                }
            }
        }
        return ret;
    }
}
