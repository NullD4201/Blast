package blast.compat;

import blast.gate.GateOwner;
import blast.gate.GateOwners;
import blast.mixin.MixinControl;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.block.Portal;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.portal.PortalForcer;
import org.jspecify.annotations.Nullable;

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

    private static final Set<String> SEARCH_METHODS = Set.of("getPortalDestination", "getExitPortal", "getDimensionTransitionFromExit", "createDimensionTransition");

    /** Whether Mixins of mods change where a vanilla portal leads. All of its classes are loaded when it is used. */
    private static final ClassValue<Boolean> CHANGED = new ClassValue<>() {
        @Override
        protected Boolean computeValue(final Class<?> type) {
            if (onlySupportsVanilla(type.asSubclass(Portal.class))) {
                return false; // does not use the code of the vanilla portal
            }
            if (NetherPortalBlock.class.isAssignableFrom(type) && MixinControl.isChanged(PortalForcer.class.getName(), Set.of())) {
                return true;
            }
            for (Class<?> parent = type; parent != null; parent = parent.getSuperclass()) {
                if (MixinControl.isChanged(parent.getName(), SEARCH_METHODS)) {
                    return true;
                }
            }
            return false;
        }
    };

    /** Whether Mixins of mods change how an entity is moved to another level, which they expect to happen at once. */
    private static final ClassValue<Boolean> CHANGES_TELEPORT = new ClassValue<>() {
        @Override
        protected Boolean computeValue(final Class<?> type) {
            for (Class<?> parent = type; parent != null && Entity.class.isAssignableFrom(parent); parent = parent.getSuperclass()) {
                if (MixinControl.isChanged(parent.getName(), Set.of("teleport"))) {
                    return true;
                }
            }
            return false;
        }
    };

    private record Place(ResourceKey<Level> level, ChunkPos chunk) {}

    private static final int MAX_DESTINATIONS = 4096;
    private static final Map<Place, ResourceKey<Level>> DESTINATIONS = new ConcurrentHashMap<>();

    private ModPortals() {}

    /**
     * Whether a mod changes the code that finds the other side of this vanilla portal. Blast has its own code for that,
     * which finds it without waiting, so the code of vanilla has to be used instead.
     */
    public static boolean isChanged(final Class<? extends Portal> type) {
        return CHANGED.get(type);
    }

    /**
     * Whether a mod changes {@link Entity#teleport} for these entities. Portals normally use a teleport that finishes
     * later in another region, which would skip the code of the mod.
     */
    public static boolean changesTeleport(final Class<? extends Entity> type) {
        return CHANGES_TELEPORT.get(type);
    }

    /** Remembers where a portal leads, because mods can choose other levels than vanilla. */
    public static void used(final ServerLevel origin, final BlockPos portal, final ServerLevel destination) {
        if (DESTINATIONS.size() >= MAX_DESTINATIONS) {
            DESTINATIONS.clear();
        }
        DESTINATIONS.put(new Place(origin.dimension(), ChunkPos.containing(portal)), destination.dimension());
    }

    /** @return the level to which the portal probably leads, null if it is not a nether portal */
    public static @Nullable ServerLevel expectedDestination(final ServerLevel origin, final BlockPos pos, final Portal portal) {
        if (!(portal instanceof NetherPortalBlock)) {
            return null;
        }
        final ResourceKey<Level> known = DESTINATIONS.get(new Place(origin.dimension(), ChunkPos.containing(pos)));
        return origin.getServer().getLevel(known != null ? known : origin.getTypeKey() == LevelStem.NETHER ? Level.OVERWORLD : Level.NETHER);
    }

    /**
     * Whether the class has its own destination without its own {@code portalAsync}. That includes subclasses of Vanilla
     * portals, which would otherwise lead to where the Vanilla portal leads.
     */
    public static boolean onlySupportsVanilla(final Class<? extends Portal> type) {
        return ONLY_VANILLA.get(type);
    }
}
