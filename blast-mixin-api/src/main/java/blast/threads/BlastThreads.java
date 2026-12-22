package blast.threads;

import blast.impl.Threads;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;

/**
 * Runs code of mods in the region that owns a position or an entity.
 *
 * <p>This class only exists in Blast. Use it in a class of its own that is only loaded if
 * {@code getClassLoader().getResource("blast/threads/BlastThreads.class") != null}.</p>
 *
 * <p>If the current code is serialized, the task is serialized as well. If it runs in several regions at the same time, so
 * does the task.</p>
 */
public final class BlastThreads {

    private BlastThreads() {}

    /** Runs the task at once if the current thread owns the position, or in the next tick of its region. */
    public static void runAt(final ServerLevel level, final BlockPos pos, final Runnable task) {
        Threads.runAt(level, pos.getX() >> 4, pos.getZ() >> 4, task);
    }

    /**
     * Runs the task at once if the current thread owns the entity, or in the next tick of the entity, even if it moved to
     * another region or world. Nothing happens if the entity was removed.
     */
    public static void runFor(final Entity entity, final Runnable task) {
        Threads.runFor(entity, task, () -> { });
    }

    /** @param removed runs instead of the task if the entity was removed */
    public static void runFor(final Entity entity, final Runnable task, final Runnable removed) {
        Threads.runFor(entity, task, removed);
    }

    /** Whether the current thread may access blocks and entities at the position. */
    public static boolean isOwned(final ServerLevel level, final BlockPos pos) {
        return Threads.isOwned(level, pos.getX() >> 4, pos.getZ() >> 4);
    }

    public static boolean isOwned(final Entity entity) {
        return Threads.isOwned(entity);
    }
}
