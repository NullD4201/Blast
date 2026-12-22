package blast.impl;

import blast.api.ModBridge;
import blast.gate.CompatGate;
import ca.spottedleaf.moonrise.common.util.TickThread;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.capabilities.BlockCapability;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.ItemCapability;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.craftbukkit.block.CraftBlock;
import org.bukkit.craftbukkit.block.data.CraftBlockData;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.craftbukkit.util.CraftNamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;

final class Mods implements ModBridge {

    static final Mods INSTANCE = new Mods();

    @Override
    public boolean isLoaded(final String modId) {
        return ModList.get().isLoaded(modId);
    }

    @Override
    public Optional<String> version(final String modId) {
        return ModList.get().getModContainerById(modId).map(mod -> mod.getModInfo().getVersion().toString());
    }

    @Override
    public Set<String> mods() {
        return ModList.get().getMods().stream().map(mod -> mod.getModId()).collect(Collectors.toUnmodifiableSet());
    }

    // ---------------------------------------------------------------- registries

    private static Set<NamespacedKey> keys(final Registry<?> registry) {
        return registry.keySet().stream().map(CraftNamespacedKey::fromMinecraft).collect(Collectors.toUnmodifiableSet());
    }

    private static <T> T find(final Registry<T> registry, final NamespacedKey id, final String kind) {
        final Identifier key = CraftNamespacedKey.toMinecraft(id);
        if (!registry.containsKey(key)) {
            throw new IllegalArgumentException("There is no " + kind + " with the id '" + id + "'");
        }
        return registry.getValue(key);
    }

    @Override
    public Set<NamespacedKey> items() {
        return keys(BuiltInRegistries.ITEM);
    }

    @Override
    public Set<NamespacedKey> blocks() {
        return keys(BuiltInRegistries.BLOCK);
    }

    @Override
    public Set<NamespacedKey> entities() {
        return keys(BuiltInRegistries.ENTITY_TYPE);
    }

    @Override
    public Set<NamespacedKey> fluids() {
        return keys(BuiltInRegistries.FLUID);
    }

    @Override
    public NamespacedKey id(final ItemStack item) {
        return CraftNamespacedKey.fromMinecraft(BuiltInRegistries.ITEM.getKey(CraftItemStack.unwrap(item).getItem()));
    }

    @Override
    public NamespacedKey id(final BlockData block) {
        return CraftNamespacedKey.fromMinecraft(BuiltInRegistries.BLOCK.getKey(((CraftBlockData) block).getState().getBlock()));
    }

    @Override
    public NamespacedKey id(final Entity entity) {
        return CraftNamespacedKey.fromMinecraft(BuiltInRegistries.ENTITY_TYPE.getKey(((CraftEntity) entity).getHandleRaw().getType()));
    }

    @Override
    public ItemStack item(final NamespacedKey id, final int amount) {
        return CraftItemStack.asBukkitCopy(new net.minecraft.world.item.ItemStack(find(BuiltInRegistries.ITEM, id, "item"), amount));
    }

    @Override
    public BlockData block(final String block) {
        return Bukkit.createBlockData(block);
    }

    @Override
    public Optional<Entity> spawn(final NamespacedKey id, final Location location) {
        final var type = find(BuiltInRegistries.ENTITY_TYPE, id, "entity");
        final ServerLevel level = Tasks.level(location);
        requireRegion(level, location.getBlockX() >> 4, location.getBlockZ() >> 4);
        final net.minecraft.world.entity.Entity entity = type.create(level, EntitySpawnReason.COMMAND);
        if (entity == null) {
            throw new IllegalArgumentException("Entities with the id '" + id + "' cannot be spawned");
        }
        entity.snapTo(location.getX(), location.getY(), location.getZ(), location.getYaw(), location.getPitch());
        return level.addFreshEntity(entity, CreatureSpawnEvent.SpawnReason.CUSTOM) ? Optional.of(entity.getBukkitEntity()) : Optional.empty();
    }

    // ---------------------------------------------------------------- capabilities

    private static final String WRONG_REGION = "A storage can only be used in the region of its block or entity, for example with RegionTasks";

    private static void requireRegion(final ServerLevel level, final int chunkX, final int chunkZ) {
        if (!TickThread.isTickThreadFor(level, chunkX, chunkZ) && !CompatGate.claim(level, chunkX, chunkZ)) {
            throw new IllegalStateException(WRONG_REGION);
        }
    }

    private static Runnable check(final Entity entity) {
        final net.minecraft.world.entity.Entity handle = ((CraftEntity) entity).getHandleRaw();
        return () -> {
            if (!TickThread.isTickThreadFor(handle) && !CompatGate.claim(handle)) {
                throw new IllegalStateException(WRONG_REGION);
            }
        };
    }

    private static @Nullable Direction direction(final @Nullable BlockFace face) {
        if (face == null) {
            return null;
        }
        final Direction direction = CraftBlock.blockFaceToNotch(face);
        if (direction == null) {
            throw new IllegalArgumentException("Not a side of a block: " + face);
        }
        return direction;
    }

    private static <T, R> Optional<R> block(final Block block, final @Nullable BlockFace side, final BlockCapability<T, @Nullable Direction> capability, final java.util.function.BiFunction<Runnable, T, R> wrapper) {
        final ServerLevel level = Tasks.level(block.getLocation());
        final BlockPos pos = ((CraftBlock) block).getPosition();
        final Runnable check = () -> requireRegion(level, pos.getX() >> 4, pos.getZ() >> 4);
        check.run();
        final T handler = level.getCapability(capability, pos, direction(side));
        return handler == null ? Optional.empty() : Optional.of(wrapper.apply(check, handler));
    }

    private static <T, R> Optional<R> entity(final Entity entity, final Function<net.minecraft.world.entity.Entity, @Nullable T> capability, final java.util.function.BiFunction<Runnable, T, R> wrapper) {
        final Runnable check = check(entity);
        check.run();
        final T handler = capability.apply(((CraftEntity) entity).getHandleRaw());
        return handler == null ? Optional.empty() : Optional.of(wrapper.apply(check, handler));
    }

    private static <T, R> Optional<R> item(final ItemStack item, final ItemCapability<T, ItemAccess> capability, final java.util.function.BiFunction<Runnable, T, R> wrapper) {
        final net.minecraft.world.item.ItemStack stack = CraftItemStack.unwrap(item);
        final T handler = stack.isEmpty() ? null : ItemAccess.forStack(stack).getCapability(capability);
        return handler == null ? Optional.empty() : Optional.of(wrapper.apply(() -> { }, handler));
    }

    @Override
    public Optional<Items> items(final Block block, final @Nullable BlockFace side) {
        return block(block, side, Capabilities.Item.BLOCK, ItemStorage::new);
    }

    @Override
    public Optional<Items> items(final Entity entity) {
        return entity(entity, handle -> handle.getCapability(Capabilities.Item.ENTITY), ItemStorage::new);
    }

    @Override
    public Optional<Items> items(final ItemStack item) {
        return item(item, Capabilities.Item.ITEM, ItemStorage::new);
    }

    @Override
    public Optional<ModBridge.Fluids> fluids(final Block block, final @Nullable BlockFace side) {
        return block(block, side, Capabilities.Fluid.BLOCK, FluidStorage::new);
    }

    @Override
    public Optional<ModBridge.Fluids> fluids(final Entity entity, final @Nullable BlockFace side) {
        return entity(entity, handle -> handle.getCapability(Capabilities.Fluid.ENTITY, direction(side)), FluidStorage::new);
    }

    @Override
    public Optional<ModBridge.Fluids> fluids(final ItemStack item) {
        return item(item, Capabilities.Fluid.ITEM, FluidStorage::new);
    }

    @Override
    public Optional<Energy> energy(final Block block, final @Nullable BlockFace side) {
        return block(block, side, Capabilities.Energy.BLOCK, EnergyStorage::new);
    }

    @Override
    public Optional<Energy> energy(final Entity entity, final @Nullable BlockFace side) {
        return entity(entity, handle -> handle.getCapability(Capabilities.Energy.ENTITY, direction(side)), EnergyStorage::new);
    }

    @Override
    public Optional<Energy> energy(final ItemStack item) {
        return item(item, Capabilities.Energy.ITEM, EnergyStorage::new);
    }

    @FunctionalInterface
    private interface Transfer {
        int apply(TransactionContext transaction);
    }

    /** A mod may call a plugin while it moves something, so there can be a transaction already. */
    @SuppressWarnings("deprecation")
    private static int transfer(final Runnable check, final boolean simulate, final Transfer transfer) {
        check.run();
        try (Transaction transaction = Transaction.open(Transaction.getCurrentOpenedTransaction())) {
            final int amount = transfer.apply(transaction);
            if (!simulate) {
                transaction.commit();
            }
            return amount;
        }
    }

    private record ItemStorage(Runnable check, ResourceHandler<ItemResource> handler) implements Items {

        private static ItemResource resource(final ItemStack item) {
            final ItemResource resource = ItemResource.of(CraftItemStack.unwrap(item));
            if (resource.isEmpty()) {
                throw new IllegalArgumentException("The item is empty");
            }
            return resource;
        }

        @Override
        public int slots() {
            this.check.run();
            return this.handler.size();
        }

        @Override
        public @Nullable ItemStack item(final int slot) {
            this.check.run();
            final ItemResource resource = this.handler.getResource(slot);
            final int amount = this.handler.getAmountAsInt(slot);
            return resource.isEmpty() || amount <= 0 ? null : CraftItemStack.asBukkitCopy(resource.toStack(amount));
        }

        @Override
        public long capacity(final int slot, final ItemStack item) {
            this.check.run();
            return this.handler.getCapacityAsLong(slot, resource(item));
        }

        @Override
        public int insert(final ItemStack item, final boolean simulate) {
            return transfer(this.check, simulate, transaction -> this.handler.insert(resource(item), item.getAmount(), transaction));
        }

        @Override
        public int insert(final int slot, final ItemStack item, final boolean simulate) {
            return transfer(this.check, simulate, transaction -> this.handler.insert(slot, resource(item), item.getAmount(), transaction));
        }

        @Override
        public int extract(final ItemStack item, final boolean simulate) {
            return transfer(this.check, simulate, transaction -> this.handler.extract(resource(item), item.getAmount(), transaction));
        }

        @Override
        public int extract(final int slot, final int amount, final boolean simulate) {
            return transfer(this.check, simulate, transaction -> {
                final ItemResource resource = this.handler.getResource(slot);
                return resource.isEmpty() ? 0 : this.handler.extract(slot, resource, amount, transaction);
            });
        }
    }

    private record FluidStorage(Runnable check, ResourceHandler<FluidResource> handler) implements ModBridge.Fluids {

        private static FluidResource resource(final NamespacedKey id) {
            final Fluid fluid = find(BuiltInRegistries.FLUID, id, "fluid");
            if (fluid == net.minecraft.world.level.material.Fluids.EMPTY) {
                throw new IllegalArgumentException("The fluid is empty");
            }
            return FluidResource.of(fluid);
        }

        @Override
        public int tanks() {
            this.check.run();
            return this.handler.size();
        }

        @Override
        public @Nullable NamespacedKey fluid(final int tank) {
            this.check.run();
            final FluidResource resource = this.handler.getResource(tank);
            return resource.isEmpty() ? null : CraftNamespacedKey.fromMinecraft(BuiltInRegistries.FLUID.getKey(resource.getFluid()));
        }

        @Override
        public long amount(final int tank) {
            this.check.run();
            return this.handler.getAmountAsLong(tank);
        }

        @Override
        public long capacity(final int tank, final NamespacedKey fluid) {
            this.check.run();
            return this.handler.getCapacityAsLong(tank, resource(fluid));
        }

        @Override
        public int insert(final NamespacedKey fluid, final int amount, final boolean simulate) {
            return transfer(this.check, simulate, transaction -> this.handler.insert(resource(fluid), amount, transaction));
        }

        @Override
        public int extract(final NamespacedKey fluid, final int amount, final boolean simulate) {
            return transfer(this.check, simulate, transaction -> this.handler.extract(resource(fluid), amount, transaction));
        }
    }

    private record EnergyStorage(Runnable check, EnergyHandler handler) implements Energy {

        private EnergyStorage {
            Objects.requireNonNull(handler);
        }

        @Override
        public long amount() {
            this.check.run();
            return this.handler.getAmountAsLong();
        }

        @Override
        public long capacity() {
            this.check.run();
            return this.handler.getCapacityAsLong();
        }

        @Override
        public int insert(final int amount, final boolean simulate) {
            return transfer(this.check, simulate, transaction -> this.handler.insert(amount, transaction));
        }

        @Override
        public int extract(final int amount, final boolean simulate) {
            return transfer(this.check, simulate, transaction -> this.handler.extract(amount, transaction));
        }
    }
}
