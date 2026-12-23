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
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Adds methods of Minecraft whose return type was changed by a patch. Mods are compiled against the original type and
 * could not find the method otherwise. Java code cannot declare two methods that differ in the return type only.
 */
public final class VanillaBridges extends SimpleClassProcessor {

    /** A method of the server and the return type that it has in Minecraft. */
    private record Bridge(String name, String parameters, String actual, String original) {}

    private static final String REFERENCE = "net/minecraft/world/entity/EntityReference";
    private static final String IDENTIFYABLE = "Lnet/minecraft/world/level/entity/UniquelyIdentifyable;";
    private static final String ENTITY = "Lnet/minecraft/world/entity/Entity;";

    private static final Map<String, List<Bridge>> BRIDGES = Map.of(
        REFERENCE, List.of(
            new Bridge("get", "(L" + REFERENCE + ";Lnet/minecraft/world/level/Level;Ljava/lang/Class;)", ENTITY, IDENTIFYABLE),
            new Bridge("getEntity", "(Lnet/minecraft/world/level/Level;Ljava/lang/Class;)", ENTITY, IDENTIFYABLE),
            new Bridge("getEntity", "(Lnet/minecraft/world/level/entity/UUIDLookup;Ljava/lang/Class;)", ENTITY, IDENTIFYABLE)
        ),
        "net/minecraft/world/entity/Entity", List.of(new Bridge("handlePortal", "()", "Z", "V")),
        "net/minecraft/world/level/dimension/end/EnderDragonFight", List.of(new Bridge("tryRespawn", "()", "Z", "V")),
        "net/minecraft/server/players/PlayerList", List.of(
            new Bridge("remove", "(Lnet/minecraft/server/level/ServerPlayer;)", "Lnet/kyori/adventure/text/Component;", "V")
        )
    );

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
        for (final Bridge bridge : BRIDGES.get(node.name)) {
            final String descriptor = bridge.parameters + bridge.actual;
            final MethodNode actual = node.methods.stream()
                .filter(method -> method.name.equals(bridge.name) && method.desc.equals(descriptor)).findFirst()
                .orElseThrow(() -> new IllegalStateException(node.name + "." + bridge.name + descriptor + " does not exist"));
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
            method.instructions.add(new MethodInsnNode(isStatic ? Opcodes.INVOKESTATIC : Opcodes.INVOKEVIRTUAL, node.name, bridge.name, descriptor, false));
            if (bridge.original.equals("V")) {
                method.instructions.add(new InsnNode(Opcodes.POP));
            }
            method.instructions.add(new InsnNode(Type.getType(bridge.original).getOpcode(Opcodes.IRETURN)));
            method.maxStack = local;
            method.maxLocals = local;
            node.methods.add(method);
        }
    }
}
