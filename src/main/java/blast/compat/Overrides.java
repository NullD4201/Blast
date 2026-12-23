package blast.compat;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.util.BlockSnapshot;

/**
 * Called by classes of mods. {@code blast.compat.VanillaOverrides} inserts the calls.
 *
 * <p>A mod may override a method to which a patch has added parameters. The added method then calls the one of the mod,
 * and the additional arguments are kept here until the mod calls the method of the superclass.</p>
 */
public final class Overrides {

    private static final class Frame {
        final Frame previous;
        final Object self;
        final int method;
        /** Null while the original method of Minecraft runs, which calls the added one. */
        final Object[] arguments;
        boolean passed;
        Object result;

        Frame(final Frame previous, final Object self, final int method, final Object[] arguments) {
            this.previous = previous;
            this.self = self;
            this.method = method;
            this.arguments = arguments;
        }
    }

    private static final ThreadLocal<Frame> CURRENT = new ThreadLocal<>();

    private Overrides() {}

    /** Before the method of the mod is called instead of the added one. */
    public static void enter(final Object self, final int method, final Object[] arguments) {
        CURRENT.set(new Frame(CURRENT.get(), self, method, arguments));
    }

    /** Before the mod calls the original method of the superclass without having been called through the added one. */
    public static void pass(final Object self, final int method) {
        enter(self, method, null);
    }

    /** @return what the added method of the superclass returned, null if the mod did not call it */
    public static Object exit() {
        final Frame frame = CURRENT.get();
        if (frame.previous == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(frame.previous);
        }
        return frame.result;
    }

    /** @return whether the added method was called by the original one of the superclass, so the mod has already run */
    public static boolean passing(final Object self, final int method) {
        final Frame frame = CURRENT.get();
        if (frame == null || frame.arguments != null || frame.passed || frame.self != self || frame.method != method) {
            return false;
        }
        frame.passed = true;
        return true;
    }

    /** @return the additional arguments, null if the method of the mod was called directly */
    public static Object[] arguments(final Object self, final int method) {
        final Frame frame = CURRENT.get();
        return frame == null || frame.self != self || frame.method != method ? null : frame.arguments;
    }

    public static void result(final Object result) {
        final Frame frame = CURRENT.get();
        if (frame != null) {
            frame.result = result;
        }
    }

    // ------------------------------------------------------------------ fields that belong to regions now

    public static boolean captureBlockSnapshots(final Level level) {
        return level.getCurrentWorldData().captureBlockSnapshots;
    }

    public static void captureBlockSnapshots(final Level level, final boolean value) {
        level.getCurrentWorldData().captureBlockSnapshots = value;
    }

    public static boolean restoringBlockSnapshots(final Level level) {
        return level.getCurrentWorldData().restoringBlockSnapshots;
    }

    public static void restoringBlockSnapshots(final Level level, final boolean value) {
        level.getCurrentWorldData().restoringBlockSnapshots = value;
    }

    public static java.util.ArrayList<BlockSnapshot> capturedBlockSnapshots(final Level level) {
        return level.getCurrentWorldData().capturedBlockSnapshots;
    }

    public static void capturedBlockSnapshots(final Level level, final java.util.ArrayList<BlockSnapshot> value) {
        level.getCurrentWorldData().capturedBlockSnapshots = value;
    }

    /** The player that an animal follows. Plugins may choose an entity that is not a player. */
    public static Player player(final LivingEntity entity) {
        return entity instanceof Player player ? player : null;
    }
}
