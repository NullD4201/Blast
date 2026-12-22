package blast.impl;

import blast.api.CustomMobs;
import blast.api.MobAI;
import blast.api.Registration;
import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.craftbukkit.entity.CraftMob;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.jspecify.annotations.Nullable;

record CustomMobsImpl(Owner owner) implements CustomMobs {

    private static final NamespacedKey KEY = new NamespacedKey("blast", "mob");
    private static final Map<String, Kind<?>> KINDS = new ConcurrentHashMap<>();

    @Override
    public <T extends Mob> Builder<T> create(final NamespacedKey id, final Class<T> type) {
        return new Description<>(this.owner, Objects.requireNonNull(id, "id"), Objects.requireNonNull(type, "type"));
    }

    private static @Nullable String id(final Entity entity) {
        return entity instanceof Mob ? entity.getPersistentDataContainer().get(KEY, PersistentDataType.STRING) : null;
    }

    private static final class Description<T extends Mob> implements Builder<T> {

        private final Owner owner;
        private final NamespacedKey id;
        private final Class<T> type;
        private final Map<Attribute, Double> attributes = new LinkedHashMap<>();
        private final Map<EquipmentSlot, ItemStack> equipment = new LinkedHashMap<>();
        private @Nullable Component name;
        private Consumer<T> setup = mob -> { };
        private BiConsumer<T, MobAI> ai = (mob, ai) -> { };
        private @Nullable BiConsumer<T, List<ItemStack>> drops;

        Description(final Owner owner, final NamespacedKey id, final Class<T> type) {
            this.owner = owner;
            this.id = id;
            this.type = type;
        }

        @Override
        public Builder<T> attribute(final Attribute attribute, final double value) {
            this.attributes.put(Objects.requireNonNull(attribute, "attribute"), value);
            return this;
        }

        @Override
        public Builder<T> name(final Component name) {
            this.name = name;
            return this;
        }

        @Override
        public Builder<T> equipment(final EquipmentSlot slot, final ItemStack item) {
            this.equipment.put(Objects.requireNonNull(slot, "slot"), item.clone());
            return this;
        }

        @Override
        public Builder<T> setup(final Consumer<T> action) {
            this.setup = this.setup.andThen(action);
            return this;
        }

        @Override
        public Builder<T> ai(final BiConsumer<T, MobAI> action) {
            this.ai = this.ai.andThen(action);
            return this;
        }

        @Override
        public Builder<T> drops(final BiConsumer<T, List<ItemStack>> action) {
            this.drops = this.drops == null ? action : this.drops.andThen(action);
            return this;
        }

        @Override
        public CustomMob<T> register() {
            this.owner.checkEnabled();
            final Kind<T> kind = new Kind<>(this);
            if (KINDS.putIfAbsent(this.id.toString(), kind) != null) {
                throw new IllegalArgumentException("There is a mob with the id '" + this.id + "' already");
            }
            kind.start();
            return kind;
        }
    }

    private static final class Kind<T extends Mob> implements CustomMob<T> {

        private final Owner owner;
        private final NamespacedKey id;
        private final Class<T> type;
        private final Map<Attribute, Double> attributes;
        private final Map<EquipmentSlot, ItemStack> equipment;
        private final @Nullable Component name;
        private final Consumer<T> setup;
        private final BiConsumer<T, MobAI> ai;
        private final @Nullable BiConsumer<T, List<ItemStack>> drops;
        /** Mobs with the behaviour. They are other objects after they were loaded again. */
        private final Map<net.minecraft.world.entity.Entity, Boolean> applied = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
        private final List<Registration> listeners = new ArrayList<>();
        private Registration registration;

        Kind(final Description<T> description) {
            this.owner = description.owner;
            this.id = description.id;
            this.type = description.type;
            this.attributes = Map.copyOf(description.attributes);
            this.equipment = Map.copyOf(description.equipment);
            this.name = description.name;
            this.setup = description.setup;
            this.ai = description.ai;
            this.drops = description.drops;
        }

        void start() {
            this.registration = this.owner.register(() -> {
                KINDS.remove(this.id.toString(), this);
                this.listeners.forEach(Registration::cancel);
            });
            this.listeners.add(EventFlows.of(this.owner, EntityAddToWorldEvent.class).where(event -> this.is(event.getEntity())).run(event -> this.apply(event.getEntity())));
            final var drops = this.drops;
            if (drops != null) {
                this.listeners.add(EventFlows.of(this.owner, EntityDeathEvent.class).where(event -> this.is(event.getEntity()))
                    .run(event -> drops.accept(this.type.cast(event.getEntity()), event.getDrops())));
            }
            for (final CraftEntity entity : entities()) {
                entity.taskScheduler.scheduleOrExecute(handle -> {
                    final Entity loaded = ((net.minecraft.world.entity.Entity) handle).getBukkitEntity();
                    if (this.is(loaded) && KINDS.get(this.id.toString()) == this) {
                        this.owner.run(() -> this.apply(loaded));
                    }
                });
            }
        }

        private static List<CraftEntity> entities() {
            final List<CraftEntity> result = new ArrayList<>();
            for (final ServerLevel level : MinecraftServer.getServer().getAllLevels()) {
                for (final net.minecraft.world.entity.Entity entity : level.moonrise$getEntityLookup().getAllCopy()) {
                    if (entity instanceof net.minecraft.world.entity.Mob) {
                        result.add(entity.getBukkitEntity());
                    }
                }
            }
            return result;
        }

        private void apply(final Entity entity) {
            if (!this.type.isInstance(entity) || this.applied.put(((CraftEntity) entity).getHandleRaw(), true) != null) {
                return;
            }
            final T mob = this.type.cast(entity);
            try {
                this.ai.accept(mob, new MobAIs(this.owner, (CraftMob) mob));
            } catch (final Throwable thr) {
                Owner.LOGGER.error("Could not set the behaviour of a mob with the id '{}'", this.id, thr);
            }
        }

        @Override
        public NamespacedKey id() {
            return this.id;
        }

        @Override
        public T spawn(final Location location) {
            if (KINDS.get(this.id.toString()) != this) {
                throw new IllegalStateException("The mob '" + this.id + "' is not registered any more");
            }
            return Objects.requireNonNull(location.getWorld(), "The location has no world").spawn(location, this.type, mob -> {
                mob.getPersistentDataContainer().set(KEY, PersistentDataType.STRING, this.id.toString());
                this.attributes.forEach((attribute, value) -> {
                    mob.registerAttribute(attribute);
                    final AttributeInstance instance = Objects.requireNonNull(mob.getAttribute(attribute));
                    instance.setBaseValue(value);
                    if (attribute == Attribute.MAX_HEALTH) {
                        mob.setHealth(instance.getValue());
                    }
                });
                if (this.name != null) {
                    mob.customName(this.name);
                    mob.setCustomNameVisible(true);
                }
                this.equipment.forEach((slot, item) -> {
                    mob.getEquipment().setItem(slot, item);
                    mob.getEquipment().setDropChance(slot, 0.0F);
                });
                mob.setRemoveWhenFarAway(false);
                this.setup.accept(mob);
            });
        }

        @Override
        public boolean is(final Entity entity) {
            return this.id.toString().equals(CustomMobsImpl.id(entity));
        }

        @Override
        public Collection<T> loaded() {
            final List<T> result = new ArrayList<>();
            for (final CraftEntity entity : entities()) {
                if (this.type.isInstance(entity) && this.is(entity)) {
                    result.add(this.type.cast(entity));
                }
            }
            return result;
        }

        @Override
        public void cancel() {
            this.registration.cancel();
        }
    }
}
