package blast.compat;

import java.util.Set;
import java.util.stream.Collectors;
import net.neoforged.neoforgespi.transformation.ProcessorName;
import net.neoforged.neoforgespi.transformation.SimpleClassProcessor;
import net.neoforged.neoforgespi.transformation.SimpleTransformationContext;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;

/**
 * Makes the array behind {@code values()} replaceable in the enums of Bukkit that get constants for the content of mods.
 * The JIT compiler treats a static final field as a constant. If it compiles {@code values()} before the last constant is
 * added, the method returns an old array forever.
 */
public final class GrowingEnums extends SimpleClassProcessor {

    /** Every enum that is passed to DynamicEnumUtil. */
    private static final Set<String> ENUMS = Set.of(
        "org.bukkit.Material",
        "org.bukkit.Particle",
        "org.bukkit.Statistic",
        "org.bukkit.World$Environment",
        "org.bukkit.entity.EntityType",
        "org.bukkit.entity.Pose",
        "org.bukkit.entity.SpawnCategory",
        "org.bukkit.event.inventory.InventoryType",
        "org.bukkit.event.player.PlayerRecipeBookSettingsChangeEvent$RecipeBookType",
        "org.bukkit.potion.PotionType"
    );

    @Override
    public ProcessorName name() {
        return new ProcessorName("blast", "growing_enums");
    }

    @Override
    public Set<Target> targets() {
        return ENUMS.stream().map(Target::new).collect(Collectors.toSet());
    }

    @Override
    public void transform(final ClassNode node, final SimpleTransformationContext context) {
        for (final FieldNode field : node.fields) {
            if (field.name.equals("$VALUES")) {
                field.access = field.access & ~Opcodes.ACC_FINAL | Opcodes.ACC_VOLATILE;
            }
        }
    }
}
