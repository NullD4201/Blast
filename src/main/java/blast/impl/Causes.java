package blast.impl;

import blast.api.Cause;
import blast.gate.GateOwner;
import io.papermc.paper.threadedregions.TickRegionScheduler;
import java.util.ArrayDeque;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/**
 * Records what causes the code that is running. The methods that enter something return the previous chain, which has to
 * be given to {@link #restore} afterwards.
 */
public final class Causes {

    private Causes() {}

    /** The chain of the current thread. May be kept to continue it later, see {@link #resume}. */
    public static @Nullable CauseNode capture() {
        return TickRegionScheduler.getCause();
    }

    public static void restore(final @Nullable CauseNode previous) {
        TickRegionScheduler.setCause(previous);
    }

    private static @Nullable CauseNode set(final @Nullable CauseNode node) {
        final CauseNode previous = capture();
        restore(node);
        return previous;
    }

    /** Continues a chain that was captured earlier, usually on another thread. */
    public static @Nullable CauseNode resume(final @Nullable CauseNode captured) {
        return set(captured);
    }

    /** The same for a task of a plugin or mod, which is added to the chain. */
    public static @Nullable CauseNode resume(final @Nullable CauseNode captured, final GateOwner owner) {
        return set(captured != null && captured.isOwner(owner) || owner.kind == GateOwner.Kind.PLATFORM ? captured : owner(captured, owner));
    }

    /** Runs a task of a plugin that was scheduled while {@code cause} was the current chain. */
    public static void runTask(final org.bukkit.plugin.Plugin plugin, final @Nullable CauseNode cause, final Runnable task) {
        final GateOwner owner = blast.gate.GateOwners.of(plugin);
        final CauseNode previous = resume(cause, owner);
        try {
            blast.gate.CompatGate.run(owner, task);
        } finally {
            restore(previous);
        }
    }

    private static CauseNode owner(final @Nullable CauseNode parent, final GateOwner owner) {
        if (parent != null) {
            return CauseNode.owner(parent, owner);
        }
        CauseNode node = owner.cause;
        if (node == null) {
            owner.cause = node = CauseNode.owner(null, owner);
        }
        return node;
    }

    private static CauseNode node(final Entity entity) {
        CauseNode node = entity.blast$cause;
        if (node == null) {
            entity.blast$cause = node = CauseNode.entity(null, entity);
        }
        return node;
    }

    /** Has to be called before the entity is added to the world for the first time. */
    public static void created(final Entity entity) {
        if (entity.blast$cause == null) {
            entity.blast$cause = CauseNode.entity(capture(), entity);
        }
    }

    /** An entity is replaced when it changes the world. */
    public static void replaced(final Entity old, final Entity entity) {
        entity.blast$cause = old.blast$cause == null ? null : CauseNode.entity(old.blast$cause.parent, entity);
    }

    /** Starts the chain of an entity that is ticked or a player whose packets are handled. */
    public static void follow(final @Nullable Entity entity) {
        restore(entity == null ? null : node(entity));
    }

    /** Runs something that a player did, for example a command that was received on another thread. */
    public static void run(final Entity entity, final Runnable task) {
        final CauseNode previous = set(node(entity));
        try {
            task.run();
        } finally {
            restore(previous);
        }
    }

    public static @Nullable CauseNode enter(final GateOwner owner) {
        final CauseNode previous = capture();
        if (owner.kind != GateOwner.Kind.PLATFORM) {
            restore(owner(previous, owner));
        }
        return previous;
    }

    public static @Nullable CauseNode enter(final Level level, final BlockPos pos, final BlockState state) {
        final CauseNode previous = capture();
        restore(CauseNode.block(previous, level, pos, state));
        return previous;
    }

    public static @Nullable CauseNode enter(final ItemStack item) {
        final CauseNode previous = capture();
        if (!item.isEmpty()) {
            restore(CauseNode.item(previous, item));
        }
        return previous;
    }

    public static @Nullable CauseNode enter(final String command) {
        final CauseNode previous = capture();
        restore(CauseNode.command(previous, command));
        return previous;
    }

    static List<Cause> toApi() {
        CauseNode node = capture();
        if (node != null && node.isOwner()) {
            node = node.parent; // the one that asks
        }
        final ArrayDeque<Cause> causes = new ArrayDeque<>();
        for (; node != null; node = node.parent) {
            causes.addFirst(node.toApi());
        }
        return List.copyOf(causes);
    }
}
