package blast.compat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.neoforged.neoforgespi.transformation.ProcessorName;
import net.neoforged.neoforgespi.transformation.SimpleClassProcessor;
import net.neoforged.neoforgespi.transformation.SimpleTransformationContext;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Adds methods of Minecraft whose return type was changed by a patch. Mods are compiled against the original type and
 * could not find the method otherwise. Java code cannot declare two methods that differ in the return type only.
 */
public final class VanillaBridges extends SimpleClassProcessor {

    /** A method of the server and the return type that it has in Minecraft. The target has the actual type and may have another name. */
    private record Bridge(String name, String parameters, String actual, String original, String target) {

        Bridge(final String name, final String parameters, final String actual, final String original) {
            this(name, parameters, actual, original, name);
        }
    }

    private static final String REFERENCE = "net/minecraft/world/entity/EntityReference";
    private static final String IDENTIFYABLE = "Lnet/minecraft/world/level/entity/UniquelyIdentifyable;";
    private static final String ENTITY = "Lnet/minecraft/world/entity/Entity;";

    private static final String TEMPT_GOAL = "net/minecraft/world/entity/ai/goal/TemptGoal";
    private static final String LIVING_ENTITY = "Lnet/minecraft/world/entity/LivingEntity;";
    private static final String PLAYER = "Lnet/minecraft/world/entity/player/Player;";

    private static final Map<String, List<Bridge>> BRIDGES = Map.ofEntries(
        Map.entry(REFERENCE, List.of(
            new Bridge("get", "(L" + REFERENCE + ";Lnet/minecraft/world/level/Level;Ljava/lang/Class;)", ENTITY, IDENTIFYABLE),
            new Bridge("getEntity", "(Lnet/minecraft/world/level/Level;Ljava/lang/Class;)", ENTITY, IDENTIFYABLE),
            new Bridge("getEntity", "(Lnet/minecraft/world/level/entity/UUIDLookup;Ljava/lang/Class;)", ENTITY, IDENTIFYABLE)
        )),
        Map.entry("net/minecraft/world/entity/Entity", List.of(new Bridge("handlePortal", "()", "Z", "V"))),
        Map.entry("net/minecraft/world/level/dimension/end/EnderDragonFight", List.of(new Bridge("tryRespawn", "()", "Z", "V"))),
        Map.entry("net/minecraft/server/players/PlayerList", List.of(
            new Bridge("remove", "(Lnet/minecraft/server/level/ServerPlayer;)", "Lnet/kyori/adventure/text/Component;", "V")
        )),
        Map.entry("net/minecraft/network/PacketProcessor", List.of(
            new Bridge("scheduleIfPossible", "(Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/protocol/Packet;)", "Z", "V")
        )),
        Map.entry("net/minecraft/world/level/block/Block", List.of(new Bridge(
            "tryDropExperience",
            "(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/util/valueproviders/IntProvider;)",
            "V", "V", "dropExperience"
        ))),
        Map.entry("net/minecraft/world/level/block/CopperGolemStatueBlock", List.of(new Bridge(
            "updatePose",
            "(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/entity/player/Player;)",
            "Lnet/minecraft/world/InteractionResult;", "V"
        ))),
        Map.entry("net/minecraft/world/entity/ai/goal/Goal", List.of(new Bridge("getFlags", "()", "Ljava/util/EnumSet;", "Ljava/util/EnumSet;", "copyFlags"))),
        Map.entry(TEMPT_GOAL, List.of())
    );

    static boolean adds(final String owner, final String name, final String desc) {
        return BRIDGES.getOrDefault(owner, List.of()).stream().anyMatch(bridge -> bridge.name.equals(name) && desc.equals(bridge.parameters + bridge.original));
    }

    @Override
    public ProcessorName name() {
        return new ProcessorName("blast", "vanilla_bridges");
    }

    @Override
    public Set<Target> targets() {
        return BRIDGES.keySet().stream().map(name -> new Target(name.replace('/', '.'))).collect(Collectors.toSet());
    }

    @Override
    public void transform(final ClassNode node, final SimpleTransformationContext context) {
        if (node.name.equals(TEMPT_GOAL)) {
            addPlayer(node);
        }
        for (final Bridge bridge : BRIDGES.get(node.name)) {
            final String descriptor = bridge.parameters + bridge.actual;
            final MethodNode actual = node.methods.stream()
                .filter(method -> method.name.equals(bridge.target) && method.desc.equals(descriptor)).findFirst()
                .orElseThrow(() -> new IllegalStateException(node.name + "." + bridge.target + descriptor + " does not exist"));
            final boolean isStatic = (actual.access & Opcodes.ACC_STATIC) != 0;
            // last, so that Mixins that only give the name still find the method with the code first
            final MethodNode method = new MethodNode(
                actual.access & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED | Opcodes.ACC_STATIC) | Opcodes.ACC_SYNTHETIC | Opcodes.ACC_BRIDGE,
                bridge.name, bridge.parameters + bridge.original, null, null
            );
            int local = 0;
            if (!isStatic) {
                method.instructions.add(new VarInsnNode(Opcodes.ALOAD, local++));
            }
            for (final Type parameter : Type.getArgumentTypes(descriptor)) {
                method.instructions.add(new VarInsnNode(parameter.getOpcode(Opcodes.ILOAD), local));
                local += parameter.getSize();
            }
            method.instructions.add(new MethodInsnNode(isStatic ? Opcodes.INVOKESTATIC : Opcodes.INVOKEVIRTUAL, node.name, bridge.target, descriptor, false));
            if (bridge.original.equals("V") && !bridge.actual.equals("V")) {
                method.instructions.add(new InsnNode(Opcodes.POP));
            }
            method.instructions.add(new InsnNode(Type.getType(bridge.original).getOpcode(Opcodes.IRETURN)));
            method.maxStack = Math.max(local, 1);
            method.maxLocals = local;
            node.methods.add(method);
        }
    }

    /** The field had the type of a player. Mods that extend the goal read it. */
    private static void addPlayer(final ClassNode node) {
        node.fields.add(new FieldNode(Opcodes.ACC_PROTECTED | Opcodes.ACC_SYNTHETIC, "player", PLAYER, null, null));
        for (final MethodNode method : node.methods) {
            for (final AbstractInsnNode insn : method.instructions.toArray()) {
                if (insn instanceof FieldInsnNode field && field.getOpcode() == Opcodes.PUTFIELD && field.owner.equals(TEMPT_GOAL) && field.name.equals("player") && field.desc.equals(LIVING_ENTITY)) {
                    final InsnList code = new InsnList();
                    code.add(new InsnNode(Opcodes.DUP2));
                    code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "blast/compat/Overrides", "player", "(" + LIVING_ENTITY + ")" + PLAYER, false));
                    code.add(new FieldInsnNode(Opcodes.PUTFIELD, TEMPT_GOAL, "player", PLAYER));
                    method.instructions.insertBefore(insn, code);
                    method.maxStack += 2;
                }
            }
        }
    }
}
