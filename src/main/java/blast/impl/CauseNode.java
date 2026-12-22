package blast.impl;

import blast.api.Cause;
import java.lang.ref.WeakReference;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.craftbukkit.util.CraftLocation;
import org.jspecify.annotations.Nullable;

/** One step of a chain of causes. Immutable, so chains can be shared between threads and kept by tasks and entities. */
public final class CauseNode {

    /** The chain of an entity contains the one of the entity that created it, so it could grow forever. */
    private static final int MAX_DEPTH = 16;

    final @Nullable CauseNode parent;
    final int depth;
    final Cause.Kind kind;
    /** An owner, a command, an item, a block, or a reference to an entity. */
    private final Object value;
    /** The type of an entity, the name of a player, or the dimension of a block. */
    private final @Nullable Object detail;
    private final @Nullable BlockPos pos;

    private CauseNode(final @Nullable CauseNode parent, final Cause.Kind kind, final Object value, final @Nullable Object detail, final @Nullable BlockPos pos) {
        CauseNode kept = parent;
        if (parent != null && parent.depth >= MAX_DEPTH) {
            // keep where it started and forget what happened in between
            while (kept.parent != null) {
                kept = kept.parent;
            }
        }
        this.parent = kept;
        this.depth = kept == null ? 1 : kept.depth + 1;
        this.kind = kind;
        this.value = value;
        this.detail = detail;
        this.pos = pos;
    }

    static CauseNode entity(final @Nullable CauseNode parent, final Entity entity) {
        // entities must not be kept in memory only because they caused something
        return entity instanceof ServerPlayer player
            ? new CauseNode(parent, Cause.Kind.PLAYER, new WeakReference<>(entity), player.getScoreboardName(), null)
            : new CauseNode(parent, Cause.Kind.ENTITY, new WeakReference<>(entity), entity.getType(), null);
    }

    static CauseNode block(final @Nullable CauseNode parent, final Level level, final BlockPos pos, final BlockState state) {
        return new CauseNode(parent, Cause.Kind.BLOCK, state, level.dimension(), pos.immutable());
    }

    static CauseNode item(final @Nullable CauseNode parent, final ItemStack item) {
        return new CauseNode(parent, Cause.Kind.ITEM, item.copy(), null, null);
    }

    static CauseNode command(final @Nullable CauseNode parent, final String command) {
        return new CauseNode(parent, Cause.Kind.COMMAND, command.startsWith("/") ? command.substring(1) : command, null, null);
    }

    static CauseNode owner(final @Nullable CauseNode parent, final blast.gate.GateOwner owner) {
        return new CauseNode(parent, owner.kind == blast.gate.GateOwner.Kind.PLUGIN ? Cause.Kind.PLUGIN : Cause.Kind.MOD, owner, null, null);
    }

    boolean isOwner() {
        return this.value instanceof blast.gate.GateOwner;
    }

    boolean isOwner(final blast.gate.GateOwner owner) {
        return this.value == owner;
    }

    Cause toApi() {
        return switch (this.kind) {
            case PLAYER, ENTITY -> {
                final Entity entity = (Entity) ((WeakReference<?>) this.value).get();
                final String id = this.detail instanceof final net.minecraft.world.entity.EntityType<?> type
                    ? BuiltInRegistries.ENTITY_TYPE.getKey(type).toString() : (String) this.detail;
                yield new Cause(this.kind, id, entity == null ? null : entity.getBukkitEntity(), null, null);
            }
            case BLOCK -> {
                @SuppressWarnings("unchecked")
                final ServerLevel level = MinecraftServer.getServer().getLevel((ResourceKey<Level>) this.detail);
                yield new Cause(this.kind, BuiltInRegistries.BLOCK.getKey(((BlockState) this.value).getBlock()).toString(), null,
                    level == null ? null : CraftLocation.toBukkit(this.pos, level), null);
            }
            case ITEM -> {
                final ItemStack item = (ItemStack) this.value;
                yield new Cause(this.kind, BuiltInRegistries.ITEM.getKey(item.getItem()).toString(), null, null, CraftItemStack.asBukkitCopy(item));
            }
            case COMMAND -> new Cause(this.kind, (String) this.value, null, null, null);
            case PLUGIN, MOD -> new Cause(this.kind, ((blast.gate.GateOwner) this.value).id, null, null, null);
        };
    }
}
