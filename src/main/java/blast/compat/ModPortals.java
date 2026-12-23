package blast.compat;

import blast.gate.GateOwner;
import blast.gate.GateOwners;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Portal;

/** Finds portals of mods that were written for Vanilla, where a portal only returns its destination. */
public final class ModPortals {

    private static final ClassValue<Boolean> ONLY_VANILLA = new ClassValue<>() {
        @Override
        protected Boolean computeValue(final Class<?> type) {
            try {
                final Class<?> destination = type.getMethod("getPortalDestination", ServerLevel.class, Entity.class, BlockPos.class).getDeclaringClass();
                final Class<?> async = type.getMethod("portalAsync", ServerLevel.class, Entity.class, BlockPos.class).getDeclaringClass();
                return destination != async && async.isAssignableFrom(destination);
            } catch (final ReflectiveOperationException | LinkageError ex) {
                // the class mentions classes that do not exist on a server
                return GateOwners.of(type) != GateOwner.PLATFORM;
            }
        }
    };

    private ModPortals() {}

    /**
     * Whether the class has its own destination without its own {@code portalAsync}. That includes subclasses of Vanilla
     * portals, which would otherwise lead to where the Vanilla portal leads.
     */
    public static boolean onlySupportsVanilla(final Class<? extends Portal> type) {
        return ONLY_VANILLA.get(type);
    }
}
