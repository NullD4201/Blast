package blast.impl;

import blast.api.BlastApi;
import blast.api.BlastProvider;
import blast.api.BlockBatch;
import blast.api.Cause;
import blast.api.ChunkAccess;
import blast.api.CustomMobs;
import blast.api.DamagePipeline;
import blast.api.EventFlow;
import blast.api.Menus;
import blast.api.MobAI;
import blast.api.ModBridge;
import blast.api.PlayerView;
import blast.api.RegionInfo;
import blast.api.RegionTasks;
import blast.gate.GateOwner;
import blast.gate.GateOwners;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.World;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.entity.CraftMob;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.plugin.Plugin;

/** Created by {@link BlastProvider}. */
public final class BlastApis extends BlastProvider {

    private static final Map<Plugin, Instance> PLUGINS = new ConcurrentHashMap<>();
    private static final Map<String, Instance> MODS = new ConcurrentHashMap<>();

    @Override
    protected BlastApi plugin(final Plugin plugin) {
        final Instance known = PLUGINS.get(plugin);
        if (known != null) {
            return known;
        }
        if (!plugin.isEnabled()) {
            throw new IllegalStateException(plugin.getName() + " is not enabled");
        }
        return PLUGINS.computeIfAbsent(plugin, key -> new Instance(new Owner(GateOwners.of(key), key)));
    }

    @Override
    protected BlastApi mod(final String modId) {
        return MODS.computeIfAbsent(modId, id -> {
            final GateOwner owner = GateOwners.mod(id);
            if (owner == null) {
                throw new IllegalArgumentException("There is no mod with the id '" + id + "', or mods are not loaded yet");
            }
            return new Instance(new Owner(owner, null));
        });
    }

    @Override
    protected List<Cause> causes() {
        return Causes.toApi();
    }

    /** Has to be called after a plugin was disabled. */
    public static void disabled(final Plugin plugin) {
        final Instance instance = PLUGINS.remove(plugin);
        if (instance != null) {
            instance.owner.close();
        }
    }

    private record Instance(Owner owner) implements BlastApi {

        @Override
        public PlayerView view(final Player player) {
            this.owner.checkEnabled();
            return new PlayerViews.Handle(this.owner, ((CraftPlayer) Objects.requireNonNull(player, "player")).getHandle());
        }

        @Override
        public MobAI ai(final Mob mob) {
            this.owner.checkEnabled();
            return new MobAIs(this.owner, (CraftMob) Objects.requireNonNull(mob, "mob"));
        }

        @Override
        public DamagePipeline damage() {
            this.owner.checkEnabled();
            return (stage, handler) -> DamageHit.register(this.owner, stage, handler);
        }

        @Override
        public RegionTasks tasks() {
            this.owner.checkEnabled();
            return new Tasks(this.owner);
        }

        @Override
        public RegionInfo regions() {
            return Regions.INSTANCE;
        }

        @Override
        public ChunkAccess chunks() {
            this.owner.checkEnabled();
            return new Chunks(this.owner);
        }

        @Override
        public ModBridge mods() {
            return Mods.INSTANCE;
        }

        @Override
        public Menus menus() {
            this.owner.checkEnabled();
            return new MenusImpl(this.owner);
        }

        @Override
        public <E extends Event> EventFlow<E> on(final Class<E> event) {
            this.owner.checkEnabled();
            return EventFlows.of(this.owner, event);
        }

        @Override
        public BlockBatch blocks(final World world) {
            this.owner.checkEnabled();
            return new BlockBatches(this.owner, ((CraftWorld) world).getHandle());
        }

        @Override
        public CustomMobs mobs() {
            this.owner.checkEnabled();
            return new CustomMobsImpl(this.owner);
        }
    }
}
