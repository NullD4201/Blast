package blast.impl;

import com.mojang.datafixers.util.Pair;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData.DataValue;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.jspecify.annotations.Nullable;

/** How entities look for one player. */
final class EntityLooks {

    /** What one owner changed. */
    static final class Look {
        final Owner owner;
        @Nullable Boolean glowing;
        @Nullable Component name;
        final Map<EquipmentSlot, ItemStack> equipment = new EnumMap<>(EquipmentSlot.class);

        Look(final Owner owner) {
            this.owner = owner;
        }

        boolean isEmpty() {
            return this.glowing == null && this.name == null && this.equipment.isEmpty();
        }
    }

    /** All changes together, where the last one counts. Never changes, so that no lock is needed to send packets. */
    private record Visible(@Nullable Boolean glowing, @Nullable Component name, Map<EquipmentSlot, ItemStack> equipment) {}

    private static final class Target {
        final List<Look> looks = new ArrayList<>(1);
        volatile Visible visible = new Visible(null, null, Map.of());
        volatile int id;

        void update() {
            Boolean glowing = null;
            Component name = null;
            final Map<EquipmentSlot, ItemStack> equipment = new EnumMap<>(EquipmentSlot.class);
            for (final Look look : this.looks) {
                glowing = look.glowing == null ? glowing : look.glowing;
                name = look.name == null ? name : look.name;
                equipment.putAll(look.equipment);
            }
            this.visible = new Visible(glowing, name, equipment);
        }
    }

    private final PlayerViews views;
    private final Map<UUID, Target> targets = new ConcurrentHashMap<>();
    /** Entities get another id whenever they are loaded. */
    private final Map<Integer, Target> ids = new ConcurrentHashMap<>();

    EntityLooks(final PlayerViews views) {
        this.views = views;
    }

    void change(final Owner owner, final CraftEntity entity, final Consumer<Look> change) {
        synchronized (this) {
            final Target target = this.targets.computeIfAbsent(entity.getUniqueId(), key -> new Target());
            Look look = null;
            for (final Look other : target.looks) {
                look = other.owner == owner ? other : look;
            }
            if (look == null) {
                look = new Look(owner);
            } else {
                target.looks.remove(look);
            }
            change.accept(look);
            if (!look.isEmpty()) {
                target.looks.add(look);
            }
            this.identify(target, entity.getEntityId());
            this.update(entity.getUniqueId(), target);
        }
        this.refresh(entity);
    }

    void remove(final Owner owner, final CraftEntity entity) {
        synchronized (this) {
            final Target target = this.targets.get(entity.getUniqueId());
            if (target == null || !target.looks.removeIf(look -> look.owner == owner)) {
                return;
            }
            this.update(entity.getUniqueId(), target);
        }
        this.refresh(entity);
    }

    void removeAll(final Owner owner) {
        for (final UUID entity : List.copyOf(this.targets.keySet())) {
            if (org.bukkit.Bukkit.getEntity(entity) instanceof final CraftEntity found) {
                this.remove(owner, found);
            } else {
                synchronized (this) {
                    final Target target = this.targets.get(entity);
                    if (target != null && target.looks.removeIf(look -> look.owner == owner)) {
                        this.update(entity, target);
                    }
                }
            }
        }
    }

    private void update(final UUID entity, final Target target) {
        target.update();
        if (target.looks.isEmpty()) {
            this.targets.remove(entity);
            this.ids.remove(target.id, target);
        }
    }

    private void identify(final Target target, final int id) {
        if (target.id != id) {
            this.ids.remove(target.id, target);
            target.id = id;
        }
        this.ids.put(id, target);
    }

    /** Sends the real values, which are replaced by {@link #outgoing}. */
    private void refresh(final CraftEntity entity) {
        entity.taskScheduler.scheduleOrExecute(handle -> {
            final Entity target = (Entity) handle;
            final ServerPlayer online = this.views.online();
            final var tracked = target.moonrise$getTrackedEntity();
            if (online == null || online != target && (tracked == null || !tracked.seenBy.contains(online.connection))) {
                return;
            }
            final var data = target.getEntityData();
            online.connection.send(new ClientboundSetEntityDataPacket(target.getId(), List.of(
                value(Entity.DATA_SHARED_FLAGS_ID, data.get(Entity.DATA_SHARED_FLAGS_ID)),
                value(Entity.DATA_CUSTOM_NAME, data.get(Entity.DATA_CUSTOM_NAME)),
                value(Entity.DATA_CUSTOM_NAME_VISIBLE, data.get(Entity.DATA_CUSTOM_NAME_VISIBLE))
            )));
            if (target instanceof final LivingEntity living) {
                final List<Pair<EquipmentSlot, ItemStack>> equipment = new ArrayList<>();
                for (final EquipmentSlot slot : EquipmentSlot.VALUES) {
                    equipment.add(Pair.of(slot, living.getItemBySlot(slot).copy()));
                }
                online.connection.send(new ClientboundSetEquipmentPacket(target.getId(), equipment, true));
            }
        });
    }

    private static <T> DataValue<T> value(final EntityDataAccessor<T> accessor, final T value) {
        return DataValue.create(accessor, value);
    }

    // ---------------------------------------------------------------- packets

    Packet<?> outgoing(final Packet<?> packet) {
        if (this.targets.isEmpty()) {
            return packet;
        }
        if (packet instanceof final ClientboundBundlePacket bundle) {
            return this.outgoing(bundle);
        }
        if (packet instanceof final ClientboundAddEntityPacket add) {
            final Target target = this.targets.get(add.getUUID());
            if (target != null) {
                synchronized (this) {
                    if (this.targets.get(add.getUUID()) == target) {
                        this.identify(target, add.getId());
                    }
                }
            }
            return packet;
        }
        if (packet instanceof final ClientboundSetEntityDataPacket data) {
            final Target target = this.ids.get(data.id());
            return target == null ? packet : new ClientboundSetEntityDataPacket(data.id(), replace(data.packedItems(), target.visible, false));
        }
        if (packet instanceof final ClientboundSetEquipmentPacket equipment) {
            final Target target = this.ids.get(equipment.getEntity());
            final Map<EquipmentSlot, ItemStack> items = target == null ? Map.of() : target.visible.equipment;
            if (items.isEmpty()) {
                return packet;
            }
            final List<Pair<EquipmentSlot, ItemStack>> slots = new ArrayList<>();
            equipment.getSlots().forEach(slot -> slots.add(items.containsKey(slot.getFirst()) ? Pair.of(slot.getFirst(), items.get(slot.getFirst())) : slot));
            return new ClientboundSetEquipmentPacket(equipment.getEntity(), slots);
        }
        return packet;
    }

    /** New entities are sent without values that are normal, so the changed ones have to be added. */
    @SuppressWarnings("unchecked")
    private Packet<?> outgoing(final ClientboundBundlePacket bundle) {
        final List<Packet<? super ClientGamePacketListener>> packets = new ArrayList<>();
        final Map<Integer, List<DataValue<?>>> added = new java.util.LinkedHashMap<>();
        for (final Packet<? super ClientGamePacketListener> packet : bundle.subPackets()) {
            packets.add((Packet<? super ClientGamePacketListener>) this.outgoing(packet));
            if (packet instanceof final ClientboundAddEntityPacket add && this.ids.containsKey(add.getId())) {
                added.put(add.getId(), List.of());
            } else if (packet instanceof final ClientboundSetEntityDataPacket data) {
                added.computeIfPresent(data.id(), (id, values) -> data.packedItems());
            }
        }
        added.forEach((id, values) -> {
            final Target target = this.ids.get(id);
            if (target == null) {
                return;
            }
            final Visible visible = target.visible;
            packets.add(new ClientboundSetEntityDataPacket(id, replace(values, visible, true)));
            if (!visible.equipment.isEmpty()) {
                final List<Pair<EquipmentSlot, ItemStack>> slots = new ArrayList<>();
                visible.equipment.forEach((slot, item) -> slots.add(Pair.of(slot, item)));
                packets.add(new ClientboundSetEquipmentPacket(id, slots));
            }
        });
        return new ClientboundBundlePacket(packets);
    }

    /** @param add whether values that are missing are added */
    private static List<DataValue<?>> replace(final List<DataValue<?>> values, final Visible visible, final boolean add) {
        final List<DataValue<?>> result = new ArrayList<>(values.size() + 3);
        byte flags = 0;
        boolean hasFlags = add;
        boolean hasName = add;
        for (final DataValue<?> value : values) {
            if (visible.glowing != null && value.id() == Entity.DATA_SHARED_FLAGS_ID.id()) {
                flags = (Byte) value.value();
                hasFlags = true;
            } else if (visible.name != null && (value.id() == Entity.DATA_CUSTOM_NAME.id() || value.id() == Entity.DATA_CUSTOM_NAME_VISIBLE.id())) {
                hasName = true;
            } else {
                result.add(value);
            }
        }
        if (hasFlags && visible.glowing != null) {
            final int glowing = 1 << Entity.FLAG_GLOWING;
            result.add(value(Entity.DATA_SHARED_FLAGS_ID, (byte) (visible.glowing ? flags | glowing : flags & ~glowing)));
        }
        if (hasName && visible.name != null) {
            result.add(value(Entity.DATA_CUSTOM_NAME, Optional.of(visible.name)));
            result.add(value(Entity.DATA_CUSTOM_NAME_VISIBLE, true));
        }
        return result;
    }
}
