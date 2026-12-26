package blast.impl;

import blast.api.Hologram;
import blast.api.PlayerView;
import io.papermc.paper.adventure.PaperAdventure;
import io.papermc.paper.threadedregions.RegionizedServer;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.shorts.Short2ObjectMap;
import it.unimi.dsi.fastutil.shorts.Short2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Location;
import org.bukkit.block.data.BlockData;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.block.data.CraftBlockData;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.craftbukkit.CraftEquipmentSlot;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.craftbukkit.util.CraftLocation;
import org.jspecify.annotations.Nullable;

/** What a player sees instead of the real world. Kept until it is reset, even while the player is offline. */
public final class PlayerViews {

    private static final Map<UUID, PlayerViews> ALL = new ConcurrentHashMap<>();

    private record Fake(Owner owner, BlockState state) {}

    private final UUID player;
    /** Dimension, chunk and block. The last block of a list is visible. Guarded by this. */
    private final Map<ResourceKey<Level>, Long2ObjectMap<Long2ObjectMap<List<Fake>>>> blocks = new HashMap<>();
    private final Map<UUID, Set<Owner>> hidden = new ConcurrentHashMap<>();
    /** The dimension that the client shows, which changes when it receives the packet and not when the player moves. */
    private volatile @Nullable ResourceKey<Level> dimension;

    final EntityLooks looks = new EntityLooks(this);
    private final Set<Text> holograms = ConcurrentHashMap.newKeySet();

    private PlayerViews(final UUID player) {
        this.player = player;
    }

    public static @Nullable PlayerViews find(final UUID player) {
        return ALL.get(player);
    }

    private static PlayerViews of(final ServerPlayer player) {
        final PlayerViews views = ALL.computeIfAbsent(player.getUUID(), PlayerViews::new);
        if (player.blast$view == null) {
            if (views.dimension == null) {
                views.dimension = player.level().dimension();
            }
            player.blast$view = views;
        }
        return views;
    }

    @Nullable ServerPlayer online() {
        final ServerPlayer online = MinecraftServer.getServer().getPlayerList().getPlayer(this.player);
        return online == null || online.connection == null ? null : online;
    }

    static void removeAll(final Owner owner) {
        for (final PlayerViews views : ALL.values()) {
            views.resetBlocks(owner);
            views.showAll(owner);
            views.looks.removeAll(owner);
            views.removeHolograms(owner);
        }
    }

    // ---------------------------------------------------------------- packets

    /** Has to be called for every packet that is sent to the player. */
    public Packet<?> outgoing(final Packet<?> packet) {
        if (packet instanceof final ClientboundBlockUpdatePacket update) {
            final BlockState state = this.visible(update.getPos());
            return state == null || state == update.getBlockState() ? packet : new ClientboundBlockUpdatePacket(update.getPos(), state);
        }
        if (packet instanceof final ClientboundSectionBlocksUpdatePacket update) {
            return this.outgoing(update);
        }
        if (packet instanceof final ClientboundRespawnPacket respawn) {
            this.dimension = respawn.commonPlayerSpawnInfo().dimension();
        } else if (packet instanceof final ClientboundLoginPacket login) {
            this.dimension = login.commonPlayerSpawnInfo().dimension();
        }
        return this.looks.outgoing(packet);
    }

    private Packet<?> outgoing(final ClientboundSectionBlocksUpdatePacket packet) {
        final Short2ObjectMap<BlockState> states = new Short2ObjectOpenHashMap<>();
        final SectionPos[] section = new SectionPos[1];
        final boolean[] changed = new boolean[1];
        packet.runUpdates((pos, state) -> {
            final BlockState fake = this.visible(pos);
            section[0] = SectionPos.of(pos);
            changed[0] |= fake != null;
            states.put(SectionPos.sectionRelativePos(pos), fake == null ? state : fake);
        });
        return changed[0] ? new ClientboundSectionBlocksUpdatePacket(section[0], states) : packet;
    }

    /** Has to be called after a packet was sent. Chunk packets are shared by all players, so they are not changed. */
    public void sent(final ServerCommonPacketListenerImpl connection, final Packet<?> packet) {
        if (!(packet instanceof final ClientboundLevelChunkWithLightPacket chunk)) {
            return;
        }
        for (final Text hologram : this.holograms) {
            // the client may have forgotten it together with the chunk
            if (hologram.isIn(this.dimension, chunk.x(), chunk.z())) {
                hologram.send(connection);
            }
        }
        final Map<BlockPos, BlockState> fakes;
        synchronized (this) {
            final var positions = this.positions(this.dimension, ChunkPos.pack(chunk.x(), chunk.z()));
            if (positions == null) {
                return;
            }
            fakes = new HashMap<>();
            positions.forEach((pos, list) -> fakes.put(BlockPos.of(pos), list.getLast().state));
        }
        sendBlocks(connection, fakes);
    }

    private static void sendBlocks(final ServerCommonPacketListenerImpl connection, final Map<BlockPos, BlockState> blocks) {
        final Map<SectionPos, Short2ObjectMap<BlockState>> sections = new HashMap<>();
        blocks.forEach((pos, state) -> sections.computeIfAbsent(SectionPos.of(pos), key -> new Short2ObjectOpenHashMap<>())
            .put(SectionPos.sectionRelativePos(pos), state));
        sections.forEach((section, states) -> connection.send(new ClientboundSectionBlocksUpdatePacket(section, states)));
    }

    // ---------------------------------------------------------------- blocks

    /** Callers hold this view's lock while looking up and using the returned entries. */
    private @Nullable Long2ObjectMap<List<Fake>> positions(final @Nullable ResourceKey<Level> level, final long chunk) {
        final var chunks = this.blocks.get(level);
        return chunks == null ? null : chunks.get(chunk);
    }

    private @Nullable List<Fake> fakes(final @Nullable ResourceKey<Level> level, final BlockPos pos) {
        final var positions = this.positions(level, ChunkPos.pack(pos));
        return positions == null ? null : positions.get(pos.asLong());
    }

    private synchronized @Nullable BlockState visible(final BlockPos pos) {
        final List<Fake> fakes = this.fakes(this.dimension, pos);
        return fakes == null ? null : fakes.getLast().state;
    }

    private synchronized void put(final Owner owner, final ResourceKey<Level> level, final BlockPos pos, final BlockState state) {
        final List<Fake> fakes = this.blocks.computeIfAbsent(level, key -> new Long2ObjectOpenHashMap<>())
            .computeIfAbsent(ChunkPos.pack(pos), key -> new Long2ObjectOpenHashMap<>())
            .computeIfAbsent(pos.asLong(), key -> new ArrayList<>(1));
        fakes.removeIf(fake -> fake.owner == owner);
        fakes.add(new Fake(owner, state));
    }

    /** @return whether there was one */
    private synchronized boolean remove(final Owner owner, final ResourceKey<Level> level, final BlockPos pos) {
        final long chunk = ChunkPos.pack(pos);
        final var positions = this.positions(level, chunk);
        if (positions == null) {
            return false;
        }
        final long key = pos.asLong();
        final List<Fake> fakes = positions.get(key);
        if (fakes == null || !fakes.removeIf(fake -> fake.owner == owner)) {
            return false;
        }
        if (fakes.isEmpty()) {
            positions.remove(key);
            if (positions.isEmpty()) {
                final var chunks = this.blocks.get(level);
                chunks.remove(chunk);
                if (chunks.isEmpty()) {
                    this.blocks.remove(level);
                }
            }
        }
        return true;
    }

    private synchronized @Nullable BlockState get(final Owner owner, final ResourceKey<Level> level, final BlockPos pos) {
        final List<Fake> fakes = this.fakes(level, pos);
        if (fakes != null) {
            for (final Fake fake : fakes) {
                if (fake.owner == owner) {
                    return fake.state;
                }
            }
        }
        return null;
    }

    private void resetBlocks(final Owner owner) {
        final Map<ResourceKey<Level>, List<BlockPos>> removed = new HashMap<>();
        synchronized (this) {
            this.blocks.forEach((level, chunks) -> chunks.values().forEach(positions -> positions.forEach((pos, fakes) -> {
                if (fakes.stream().anyMatch(fake -> fake.owner == owner)) {
                    removed.computeIfAbsent(level, key -> new ArrayList<>()).add(BlockPos.of(pos));
                }
            })));
            removed.forEach((level, positions) -> positions.forEach(pos -> this.remove(owner, level, pos)));
        }
        removed.forEach(this::sendReal);
    }

    /** Sends the real blocks, which are replaced by {@link #outgoing} if another plugin changed them as well. */
    private void sendReal(final ResourceKey<Level> dimension, final List<BlockPos> positions) {
        final ServerLevel level = MinecraftServer.getServer().getLevel(dimension);
        if (level == null || !dimension.equals(this.dimension) || this.online() == null) {
            return;
        }
        final Map<ChunkPos, List<BlockPos>> chunks = new HashMap<>();
        positions.forEach(pos -> chunks.computeIfAbsent(ChunkPos.containing(pos), key -> new ArrayList<>()).add(pos));
        chunks.forEach((pos, inChunk) -> {
            if (level.getChunkIfLoaded(pos.x(), pos.z()) == null) {
                return; // the client does not have it either
            }
            RegionizedServer.getInstance().taskQueue.queueOrExecuteTickTask(level, pos.x(), pos.z(), () -> {
                final LevelChunk chunk = level.getChunkIfLoaded(pos.x(), pos.z());
                final ServerPlayer online = this.online();
                if (chunk == null || online == null || !dimension.equals(this.dimension)) {
                    return;
                }
                final Map<BlockPos, BlockState> states = new HashMap<>();
                inChunk.forEach(block -> states.put(block, chunk.getBlockState(block)));
                sendBlocks(online.connection, states);
                for (final BlockPos block : inChunk) {
                    final BlockEntity entity = chunk.getBlockEntity(block);
                    final Packet<?> update = entity == null ? null : entity.getUpdatePacket();
                    if (update != null) {
                        online.connection.send(update);
                    }
                }
            });
        });
    }

    // ---------------------------------------------------------------- entities

    public boolean hides(final UUID entity) {
        return !this.hidden.isEmpty() && this.hidden.containsKey(entity);
    }

    private void hide(final Owner owner, final CraftEntity entity) {
        final boolean[] first = new boolean[1];
        this.hidden.compute(entity.getUniqueId(), (key, owners) -> {
            first[0] = owners == null;
            final Set<Owner> result = owners == null ? ConcurrentHashMap.newKeySet() : owners;
            result.add(owner);
            return result;
        });
        if (first[0]) {
            this.updateTracking(entity);
        }
    }

    /** @return whether it is visible now and was not before */
    private boolean show(final Owner owner, final UUID entity) {
        final boolean[] last = new boolean[1];
        this.hidden.computeIfPresent(entity, (key, owners) -> {
            last[0] = owners.remove(owner) && owners.isEmpty();
            return owners.isEmpty() ? null : owners;
        });
        return last[0];
    }

    private void showAll(final Owner owner) {
        for (final UUID entity : List.copyOf(this.hidden.keySet())) {
            if (this.show(owner, entity) && org.bukkit.Bukkit.getEntity(entity) instanceof final CraftEntity found) {
                this.updateTracking(found);
            }
        }
    }

    private void updateTracking(final CraftEntity entity) {
        entity.taskScheduler.scheduleOrExecute(handle -> {
            final net.minecraft.world.entity.Entity target = (net.minecraft.world.entity.Entity) handle;
            final ServerPlayer online = this.online();
            if (online == null || online == target) {
                return;
            }
            final boolean visible = online.getBukkitEntity().canSee(target.getBukkitEntity());
            if (target instanceof final ServerPlayer other && other.sentListPacket && online.sentListPacket) {
                online.connection.send(visible
                    ? ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(other), online)
                    : new ClientboundPlayerInfoRemovePacket(List.of(other.getUUID())));
            }
            final ChunkMap.TrackedEntity tracked = target.moonrise$getTrackedEntity();
            if (tracked == null) {
                return;
            }
            if (!visible) {
                tracked.removePlayer(online);
            } else if (online.level() == target.level() && ca.spottedleaf.moonrise.common.util.TickThread.isTickThreadFor(online)) {
                tracked.updatePlayer(online);
            } // otherwise it is tracked when they are in the same region
        });
    }

    // ---------------------------------------------------------------- holograms

    private void removeHolograms(final Owner owner) {
        for (final Text hologram : this.holograms) {
            if (hologram.owner == owner) {
                hologram.remove();
            }
        }
    }

    /** An entity that only exists in the client. */
    private final class Text implements Hologram {

        final Owner owner;
        private final int id = MinecraftServer.getServer().overworld().getNextEntityId();
        private final UUID uuid = UUID.randomUUID();
        private Location location;
        private net.minecraft.network.chat.Component text;

        Text(final Owner owner, final Location location, final Component text) {
            this.owner = owner;
            this.location = location.clone();
            this.text = PaperAdventure.asVanilla(text);
        }

        synchronized boolean isIn(final @Nullable ResourceKey<Level> dimension, final int chunkX, final int chunkZ) {
            return this.location.getBlockX() >> 4 == chunkX && this.location.getBlockZ() >> 4 == chunkZ && Handle.dimension(this.location).equals(dimension);
        }

        synchronized void send(final ServerCommonPacketListenerImpl connection) {
            connection.send(new ClientboundAddEntityPacket(this.id, this.uuid, this.location.getX(), this.location.getY(), this.location.getZ(),
                0.0F, 0.0F, EntityTypes.TEXT_DISPLAY, 0, Vec3.ZERO, 0.0));
            connection.send(new ClientboundSetEntityDataPacket(this.id, List.of(
                SynchedEntityData.DataValue.create(Display.DATA_BILLBOARD_RENDER_CONSTRAINTS_ID, (byte) Display.BillboardConstraints.CENTER.ordinal()),
                SynchedEntityData.DataValue.create(Display.TextDisplay.DATA_TEXT_ID, this.text))));
        }

        void show() {
            final ServerPlayer online = PlayerViews.this.online();
            if (online != null && PlayerViews.this.holograms.contains(this) && Handle.dimension(this.location()).equals(PlayerViews.this.dimension)) {
                this.send(online.connection);
            }
        }

        private void hide() {
            final ServerPlayer online = PlayerViews.this.online();
            if (online != null) {
                online.connection.send(new ClientboundRemoveEntitiesPacket(this.id));
            }
        }

        @Override
        public void text(final Component text) {
            synchronized (this) {
                this.text = PaperAdventure.asVanilla(text);
            }
            this.show();
        }

        @Override
        public void move(final Location location) {
            Handle.dimension(location);
            synchronized (this) {
                this.location = location.clone();
            }
            this.hide();
            this.show();
        }

        @Override
        public synchronized Location location() {
            return this.location.clone();
        }

        @Override
        public void remove() {
            if (PlayerViews.this.holograms.remove(this)) {
                this.hide();
            }
        }
    }

    /** The view of one plugin or mod. */
    record Handle(Owner owner, ServerPlayer player) implements PlayerView {

        private static ResourceKey<Level> dimension(final Location location) {
            return ((CraftWorld) Objects.requireNonNull(location.getWorld(), "The location has no world")).getHandle().dimension();
        }

        @Override
        public void setBlock(final Location location, final BlockData block) {
            this.setBlocks(Map.of(location, block));
        }

        @Override
        public void setBlocks(final Map<Location, BlockData> blocks) {
            this.owner.checkEnabled();
            final PlayerViews views = of(this.player);
            final Map<BlockPos, BlockState> visible = new HashMap<>();
            blocks.forEach((location, block) -> {
                final BlockPos pos = CraftLocation.toBlockPos(location);
                final ResourceKey<Level> dimension = dimension(location);
                final BlockState state = ((CraftBlockData) block).getState();
                views.put(this.owner, dimension, pos, state);
                if (dimension.equals(views.dimension)) {
                    visible.put(pos, state);
                }
            });
            final ServerPlayer online = views.online();
            if (online != null) {
                sendBlocks(online.connection, visible);
            }
        }

        @Override
        public void resetBlock(final Location location) {
            final PlayerViews views = find(this.player.getUUID());
            final BlockPos pos = CraftLocation.toBlockPos(location);
            if (views != null && views.remove(this.owner, dimension(location), pos)) {
                views.sendReal(dimension(location), List.of(pos));
            }
        }

        @Override
        public void resetBlocks() {
            final PlayerViews views = find(this.player.getUUID());
            if (views != null) {
                views.resetBlocks(this.owner);
            }
        }

        @Override
        public @Nullable BlockData block(final Location location) {
            final PlayerViews views = find(this.player.getUUID());
            final BlockState state = views == null ? null : views.get(this.owner, dimension(location), CraftLocation.toBlockPos(location));
            return state == null ? null : CraftBlockData.createData(state);
        }

        @Override
        public void hide(final org.bukkit.entity.Entity entity) {
            this.owner.checkEnabled();
            if (entity.getUniqueId().equals(this.player.getUUID())) {
                throw new IllegalArgumentException("A player cannot be hidden from themselves");
            }
            of(this.player).hide(this.owner, (CraftEntity) entity);
        }

        @Override
        public void show(final org.bukkit.entity.Entity entity) {
            final PlayerViews views = find(this.player.getUUID());
            if (views != null && views.show(this.owner, entity.getUniqueId())) {
                views.updateTracking((CraftEntity) entity);
            }
        }

        @Override
        public boolean isHidden(final org.bukkit.entity.Entity entity) {
            final PlayerViews views = find(this.player.getUUID());
            final Set<Owner> owners = views == null ? null : views.hidden.get(entity.getUniqueId());
            return owners != null && owners.contains(this.owner);
        }

        @Override
        public void glow(final org.bukkit.entity.Entity entity, final @Nullable Boolean glowing) {
            this.owner.checkEnabled();
            of(this.player).looks.change(this.owner, (CraftEntity) entity, look -> look.glowing = glowing);
        }

        @Override
        public void name(final org.bukkit.entity.Entity entity, final @Nullable Component name) {
            this.owner.checkEnabled();
            final var text = name == null ? null : PaperAdventure.asVanilla(name);
            of(this.player).looks.change(this.owner, (CraftEntity) entity, look -> look.name = text);
        }

        @Override
        public void equipment(final org.bukkit.entity.Entity entity, final org.bukkit.inventory.EquipmentSlot slot, final org.bukkit.inventory.@Nullable ItemStack item) {
            this.owner.checkEnabled();
            final var stack = item == null ? null : CraftItemStack.asNMSCopy(item);
            final var key = CraftEquipmentSlot.getNMS(slot);
            of(this.player).looks.change(this.owner, (CraftEntity) entity, look -> {
                if (stack == null) {
                    look.equipment.remove(key);
                } else {
                    look.equipment.put(key, stack);
                }
            });
        }

        @Override
        public void resetEntity(final org.bukkit.entity.Entity entity) {
            final PlayerViews views = find(this.player.getUUID());
            if (views != null) {
                views.looks.remove(this.owner, (CraftEntity) entity);
            }
        }

        @Override
        public Hologram hologram(final Location location, final Component text) {
            this.owner.checkEnabled();
            dimension(location);
            final PlayerViews views = of(this.player);
            final Text hologram = views.new Text(this.owner, location, text);
            views.holograms.add(hologram);
            hologram.show();
            return hologram;
        }

        @Override
        public void reset() {
            final PlayerViews views = find(this.player.getUUID());
            if (views != null) {
                views.looks.removeAll(this.owner);
                views.removeHolograms(this.owner);
                views.resetBlocks(this.owner);
                views.showAll(this.owner);
            }
        }
    }
}
