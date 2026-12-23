package blast.mixin;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentSkipListMap;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforgespi.language.IModFileInfo;
import net.neoforged.neoforgespi.language.IModInfo;
import net.neoforged.neoforgespi.transformation.ClassProcessor;
import net.neoforged.neoforgespi.transformation.ClassProcessorIds;
import net.neoforged.neoforgespi.transformation.ProcessorName;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Changes the Mixin classes of mods before Mixin reads them, so that the code they add to Minecraft runs inside the
 * compatibility gate, or not at all if {@code blast-config/mixins.yml} or a
 * {@link blast.mixin.api.BlastMixinPolicy} says so.
 *
 * <p>Only injected and overwritten methods are affected. Accessors, interfaces and new members stay even when a Mixin is
 * disabled, because other code of the mod may depend on them.</p>
 */
public final class MixinControl implements ClassProcessor {

    public enum Action { AUTO, SERIALIZE, PARALLEL, DISABLE }

    /** A method that a Mixin adds to Minecraft. */
    public record Handler(String name, String kind, Action action, String source, Set<String> methods) {}

    /** What to do with a method, and which rule or annotation says so. */
    private record Decision(Action action, String source) {}

    /** A Mixin that was loaded. Mixins are loaded together with the class they change. */
    public record Applied(String mod, String modVersion, String mixin, List<String> targets, List<Handler> handlers, List<String> warnings) {}

    private record Mod(String id, String version) {}

    private static final Logger LOGGER = LoggerFactory.getLogger("Blast");
    private static final Map<String, Applied> APPLIED = new ConcurrentSkipListMap<>();
    private static final List<MixinRule> FILE_RULES = MixinRule.load();
    /** Rules of mods, the strictest first. */
    private static volatile List<MixinRule> modRules = List.of();

    private static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String OVERWRITE = "Lorg/spongepowered/asm/mixin/Overwrite;";
    private static final String UNIQUE = "Lorg/spongepowered/asm/mixin/Unique;";
    private static final String PARALLEL = "Lblast/mixin/api/BlastParallel;";
    private static final String GATE = "blast/gate/MixinGate";

    /** Parts of the server that Blast replaced, so code added to them may never run or run on several threads. */
    private static final List<String> REPLACED = List.of(
        "ca.spottedleaf.moonrise.", "io.papermc.paper.threadedregions.",
        "net.minecraft.server.level.ServerChunkCache", "net.minecraft.server.level.ChunkMap", "net.minecraft.server.level.DistanceManager",
        "net.minecraft.server.level.ThreadedLevelLightEngine", "net.minecraft.server.network.ServerConnectionListener"
    );
    private static final Map<String, Set<String>> REPLACED_METHODS = Map.of(
        "net.minecraft.server.MinecraftServer", Set.of("runServer", "tickServer", "tickChildren", "waitUntilNextTick", "managedBlock", "pollTask"),
        "net.minecraft.server.level.ServerLevel", Set.of("tick", "tickTime", "tickNonPassenger", "tickPassenger"),
        "net.minecraft.world.level.Level", Set.of("tickBlockEntities", "guardEntityTick")
    );

    private final MovedMethods movedMethods = new MovedMethods();
    private Map<String, Mod> packages;

    public static Collection<Applied> applied() {
        return APPLIED.values();
    }

    /** @return whether an active Mixin of a mod changes one of the methods, or any method if none is given */
    public static boolean isChanged(final String target, final Set<String> methods) {
        for (final Applied mixin : APPLIED.values()) {
            if (mixin.targets.contains(target)) {
                for (final Handler handler : mixin.handlers) {
                    if (handler.action != Action.DISABLE && (methods.isEmpty() || !Collections.disjoint(methods, handler.methods))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    public static List<MixinRule> rules() {
        final List<MixinRule> ret = new ArrayList<>(FILE_RULES);
        ret.addAll(modRules);
        return ret;
    }

    @Override
    public ProcessorName name() {
        return new ProcessorName("blast", "mixin_control");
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
        this.movedMethods.link(context.bytecodeProvider());
    }

    @Override
    public boolean handlesClass(final SelectionContext context) {
        return !context.empty() && this.find(context.type().getClassName()) != null;
    }

    private Mod find(final String className) {
        Map<String, Mod> packages = this.packages;
        if (packages == null) {
            final FMLLoader loader = FMLLoader.getCurrentOrNull();
            final LoadingModList mods = loader == null ? null : loader.getLoadingModList();
            if (mods == null) {
                return null;
            }
            this.packages = packages = findPackages(mods);
        }
        if (packages.isEmpty()) {
            return null;
        }
        for (int dot = className.lastIndexOf('.'); dot > 0; dot = className.lastIndexOf('.', dot - 1)) {
            final Mod mod = packages.get(className.substring(0, dot));
            if (mod != null) {
                return mod;
            }
        }
        return null;
    }

    private static Map<String, Mod> findPackages(final LoadingModList mods) {
        final Map<String, Mod> ret = new HashMap<>();
        modRules = MixinPolicies.load(mods);
        for (final var info : mods.getModFiles()) {
            for (final var config : info.getFile().getMixinConfigs()) {
                try {
                    final byte[] content = info.getFile().getContents().readFile(config.config());
                    if (content == null) {
                        continue;
                    }
                    final JsonObject json = JsonParser.parseString(new String(content, StandardCharsets.UTF_8)).getAsJsonObject();
                    final JsonElement name = json.get("package");
                    if (name != null && !((IModFileInfo)info).getMods().isEmpty()) {
                        final IModInfo mod = ((IModFileInfo)info).getMods().getFirst();
                        ret.put(name.getAsString(), new Mod(mod.getModId(), mod.getVersion().toString()));
                        warnAboutUnusedRules(mod, json, name.getAsString());
                    }
                } catch (final IOException | RuntimeException ex) {
                    LOGGER.warn("Could not read the mixin config {} of {}", config.config(), info.getFile().getFileName(), ex);
                }
            }
        }
        return ret;
    }

    private static void warnAboutUnusedRules(final IModInfo mod, final JsonObject config, final String packageName) {
        final Set<String> names = new LinkedHashSet<>();
        for (final String list : List.of("mixins", "client", "server")) {
            if (config.get(list) instanceof JsonArray array) {
                array.forEach(element -> names.add(packageName + "." + element.getAsString()));
            }
        }
        for (final MixinRule rule : rules()) {
            if (!rule.mod().equals(mod.getModId())) {
                continue;
            }
            if (!rule.matchesVersion(mod.getVersion().toString())) {
                LOGGER.warn("{}: the rule for {} is not applied, because it is made for {} {} and not for {}",
                    rule.source(), rule.mixin(), rule.mod(), rule.versions(), mod.getVersion());
            } else if (names.contains(rule.mixin())) {
                rule.markFound();
            }
        }
    }

    @Override
    public ComputeFlags processClass(final TransformationContext context) {
        final ClassNode node = context.node();
        final AnnotationNode mixin = annotation(node.invisibleAnnotations, MIXIN);
        final String name = context.type().getClassName();
        final Mod mod = this.find(name);
        if (mixin == null || mod == null) {
            return ComputeFlags.NO_REWRITE;
        }

        final List<String> targets = targets(mixin);
        final List<Handler> handlers = new ArrayList<>();
        final Set<String> warnings = new LinkedHashSet<>();
        boolean changed = false;
        for (final MethodNode method : List.copyOf(node.methods)) {
            final List<AnnotationNode> injectors = injectors(method);
            final boolean overwrite = annotation(method.visibleAnnotations, OVERWRITE) != null || annotation(method.invisibleAnnotations, OVERWRITE) != null;
            if (injectors.isEmpty() && !overwrite) {
                continue;
            }
            final Decision decision = decide(mod, name, node, method);
            final Action action = decision.action;
            final String kind = overwrite ? "Overwrite" : simpleName(injectors.getFirst().desc);
            handlers.add(new Handler(method.name, kind, action, decision.source, overwrite ? Set.of(method.name) : selectedMethods(injectors)));
            if (action != Action.DISABLE) {
                this.inspect(node, method, targets, injectors, overwrite, warnings);
                final Set<String> moved = this.movedMethods.adapt(node, method, targets, injectors);
                if (!moved.isEmpty()) {
                    LOGGER.debug("Adapted {}#{} of {} to the changed parameters of {}", name, method.name, mod.id, moved);
                    changed = true;
                }
            }
            switch (action) {
                case DISABLE -> {
                    disable(node, method, overwrite);
                    changed = true;
                }
                case AUTO, SERIALIZE -> {
                    if ((method.access & Opcodes.ACC_ABSTRACT) == 0) {
                        serialize(method, mod.id, action == Action.SERIALIZE ? "enterAlways" : "enter");
                        changed = true;
                    }
                }
                case PARALLEL -> {}
            }
        }
        if (!handlers.isEmpty() && APPLIED.put(name, new Applied(mod.id, mod.version, name, targets, List.copyOf(handlers), List.copyOf(warnings))) == null) {
            for (final String warning : warnings) {
                LOGGER.warn("The Mixin {} of {} {} {}", name, mod.id, mod.version, warning);
            }
        }
        return changed ? ComputeFlags.COMPUTE_MAXS : ComputeFlags.NO_REWRITE;
    }

    private static Decision decide(final Mod mod, final String mixin, final ClassNode node, final MethodNode method) {
        MixinRule rule = findRule(FILE_RULES, mod, mixin, method.name);
        if (rule == null) {
            rule = findRule(modRules, mod, mixin, method.name);
        }
        if (rule != null) {
            return new Decision(rule.action(), rule.source());
        }
        final boolean parallel = annotation(method.invisibleAnnotations, PARALLEL) != null || annotation(node.invisibleAnnotations, PARALLEL) != null;
        return parallel ? new Decision(Action.PARALLEL, "@BlastParallel") : new Decision(Action.AUTO, "");
    }

    /** Rules about the method come before rules about the whole Mixin, and then the first one is used. */
    private static MixinRule findRule(final List<MixinRule> rules, final Mod mod, final String mixin, final String handler) {
        MixinRule ret = null;
        for (final MixinRule rule : rules) {
            if (rule.mod().equals(mod.id) && rule.mixin().equals(mixin) && rule.matchesVersion(mod.version)) {
                if (handler.equals(rule.handler())) {
                    rule.markFound();
                    return rule;
                }
                if (rule.handler() == null && ret == null) {
                    ret = rule;
                }
            }
        }
        return ret;
    }

    /** Leaves the method in place, because other methods of the Mixin may call it, but does not add it to the target. */
    private static void disable(final ClassNode node, final MethodNode method, final boolean overwrite) {
        if (overwrite) {
            node.methods.remove(method); // callers use the method of the target
            return;
        }
        for (final List<AnnotationNode> annotations : java.util.Arrays.asList(method.visibleAnnotations, method.invisibleAnnotations)) {
            if (annotations != null) {
                annotations.removeIf(annotation -> isInjector(annotation.desc));
            }
        }
        method.visibleParameterAnnotations = null;
        method.invisibleParameterAnnotations = null;
        if (method.visibleAnnotations == null) {
            method.visibleAnnotations = new ArrayList<>();
        }
        method.visibleAnnotations.add(new AnnotationNode(UNIQUE));
    }

    /** Surrounds the method with a call to {@code MixinGate}. */
    private static void serialize(final MethodNode method, final String mod, final String enter) {
        final int entered = method.maxLocals;
        final int thrown = entered + 1;
        final LabelNode start = new LabelNode();
        final LabelNode end = new LabelNode();
        final LabelNode handler = new LabelNode();

        final InsnList head = new InsnList();
        head.add(new LdcInsnNode(mod));
        head.add(new MethodInsnNode(Opcodes.INVOKESTATIC, GATE, enter, "(Ljava/lang/String;)Z", false));
        head.add(new VarInsnNode(Opcodes.ISTORE, entered));
        head.add(start);

        for (final AbstractInsnNode insn : method.instructions.toArray()) {
            if (insn.getOpcode() >= Opcodes.IRETURN && insn.getOpcode() <= Opcodes.RETURN) {
                method.instructions.insertBefore(insn, exit(entered));
            }
        }
        method.instructions.insert(head);
        method.instructions.add(end);
        method.instructions.add(handler);
        method.instructions.add(new VarInsnNode(Opcodes.ASTORE, thrown));
        method.instructions.add(exit(entered));
        method.instructions.add(new VarInsnNode(Opcodes.ALOAD, thrown));
        method.instructions.add(new InsnNode(Opcodes.ATHROW));
        // last, so that the handlers of the method itself come first
        method.tryCatchBlocks.add(new TryCatchBlockNode(start, end, handler, null));
        method.maxLocals = thrown + 1;
    }

    private static InsnList exit(final int entered) {
        final InsnList ret = new InsnList();
        ret.add(new VarInsnNode(Opcodes.ILOAD, entered));
        ret.add(new MethodInsnNode(Opcodes.INVOKESTATIC, GATE, "exit", "(Z)V", false));
        return ret;
    }

    private void inspect(
        final ClassNode node, final MethodNode method, final List<String> targets, final List<AnnotationNode> injectors,
        final boolean overwrite, final Set<String> warnings
    ) {
        if (overwrite) {
            warnings.add("replaces the whole method " + method.name);
        }
        for (final AbstractInsnNode insn : method.instructions) {
            if (insn.getOpcode() == Opcodes.PUTSTATIC && insn instanceof FieldInsnNode field && field.owner.equals(node.name)) {
                warnings.add("keeps state in the static field " + field.name + ", which several regions would share");
            } else if (insn.getOpcode() == Opcodes.GETSTATIC && insn instanceof FieldInsnNode field && field.owner.equals(node.name)
                && isShared(node, field.name) && isCollection(field.desc)) {
                warnings.add("uses the static collection " + field.name + ", which several regions would share");
            }
        }
        for (final String target : targets) {
            for (final String replaced : REPLACED) {
                if (target.startsWith(replaced)) {
                    warnings.add("changes " + target + ", which works differently in Blast");
                }
            }
            final Set<String> methods = REPLACED_METHODS.getOrDefault(target, Set.of());
            for (final AnnotationNode injector : injectors) {
                for (final String called : selectedMethods(List.of(injector))) {
                    if (methods.contains(called)) {
                        warnings.add("changes " + target + "#" + called + ", which works differently in Blast");
                    }
                }
            }
        }
    }

    /** @return the names of the methods of Minecraft that the injectors change */
    private static Set<String> selectedMethods(final List<AnnotationNode> injectors) {
        final Set<String> ret = new LinkedHashSet<>();
        for (final AnnotationNode injector : injectors) {
            if (value(injector, "method") instanceof List<?> names) {
                names.forEach(selector -> ret.add(selector.toString().replaceFirst("\\(.*", "").replaceFirst("^L[^;]*;", "")));
            }
        }
        return ret;
    }

    private static boolean isShared(final ClassNode node, final String name) {
        for (final FieldNode field : node.fields) {
            if (field.name.equals(name)) {
                // shadowed fields belong to the target
                return annotation(field.visibleAnnotations, "Lorg/spongepowered/asm/mixin/Shadow;") == null;
            }
        }
        return false;
    }

    private static boolean isCollection(final String desc) {
        return desc.startsWith("Ljava/util/") && !desc.startsWith("Ljava/util/concurrent/") && (desc.endsWith("Map;") || desc.endsWith("List;")
            || desc.endsWith("Set;") || desc.endsWith("Queue;") || desc.endsWith("Deque;") || desc.endsWith("Collection;"))
            || desc.startsWith("Lit/unimi/dsi/fastutil/");
    }

    private static List<AnnotationNode> injectors(final MethodNode method) {
        final List<AnnotationNode> ret = new ArrayList<>();
        for (final List<AnnotationNode> annotations : java.util.Arrays.asList(method.visibleAnnotations, method.invisibleAnnotations)) {
            if (annotations != null) {
                annotations.stream().filter(annotation -> isInjector(annotation.desc) && !annotation.desc.endsWith("/Group;")).forEach(ret::add);
            }
        }
        return ret;
    }

    private static boolean isInjector(final String desc) {
        return desc.startsWith("Lorg/spongepowered/asm/mixin/injection/") || desc.startsWith("Lcom/llamalad7/mixinextras/injector/");
    }

    private static List<String> targets(final AnnotationNode mixin) {
        final Map<String, Boolean> ret = new TreeMap<>();
        if (value(mixin, "value") instanceof List<?> classes) {
            classes.forEach(type -> ret.put(((Type)type).getClassName(), true));
        }
        if (value(mixin, "targets") instanceof List<?> names) {
            names.forEach(name -> ret.put(name.toString().replace('/', '.'), true));
        }
        return List.copyOf(ret.keySet());
    }

    private static Object value(final AnnotationNode annotation, final String name) {
        if (annotation.values != null) {
            for (int i = 0; i < annotation.values.size(); i += 2) {
                if (annotation.values.get(i).equals(name)) {
                    return annotation.values.get(i + 1);
                }
            }
        }
        return null;
    }

    private static AnnotationNode annotation(final List<AnnotationNode> annotations, final String desc) {
        if (annotations != null) {
            for (final AnnotationNode annotation : annotations) {
                if (annotation.desc.equals(desc)) {
                    return annotation;
                }
            }
        }
        return null;
    }

    private static String simpleName(final String desc) {
        return desc.substring(desc.lastIndexOf('/') + 1, desc.length() - 1);
    }
}
