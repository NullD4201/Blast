package blast.compat;

import it.unimi.dsi.fastutil.longs.AbstractLong2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import it.unimi.dsi.fastutil.objects.ObjectSets;
import java.io.IOException;
import java.io.Writer;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.entity.EntityLookup;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.entity.LevelEntityGetter;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.level.entity.Visibility;
import net.minecraft.util.AbortableIterationConsumer;
import org.jspecify.annotations.Nullable;

/**
 * The entity storage of Minecraft as mods know it. The entities themselves are stored by the chunk system, and chunks
 * are always loaded together with their entities.
 */
public final class LevelEntityManager extends PersistentEntitySectionManager<Entity> {

    private final ServerLevel level;

    public LevelEntityManager(final ServerLevel level) {
        super(new Visible(level), new LoadedChunks(level));
        this.level = level;
    }

    @Override
    public List<Entity> getEntities(final ChunkPos pos) {
        final var slices = this.level.moonrise$getEntityLookup().getChunk(pos.x(), pos.z());
        return slices == null ? List.of() : slices.getAllEntities();
    }

    @Override
    public boolean isPending(final long chunkKey) {
        return false;
    }

    @Override
    public boolean addNewEntity(final Entity entity) {
        return this.level.moonrise$getEntityLookup().addNewEntity(entity);
    }

    @Override
    public boolean addNewEntityWithoutEvent(final Entity entity) {
        return this.level.moonrise$getEntityLookup().addNewEntity(entity, false);
    }

    @Override
    public boolean isTicking(final ChunkPos pos) {
        return this.level.isPositionEntityTicking(pos.getWorldPosition());
    }

    @Override
    public void addLegacyChunkEntities(final Stream<Entity> entities) {
        entities.forEach(this::addNewEntityWithoutEvent);
    }

    @Override
    public void addWorldGenChunkEntities(final Stream<Entity> entities) {
        entities.forEach(this::addNewEntityWithoutEvent);
    }

    @Override
    public void updateChunkStatus(final ChunkPos pos, final FullChunkStatus status) {
        this.updateChunkStatus(pos, Visibility.fromFullChunkStatus(status));
    }

    /** Loads the chunk if it has to be visible. The chunk system unloads it when nothing needs it any more. */
    @Override
    public void updateChunkStatus(final ChunkPos pos, final Visibility status) {
        if (status.isAccessible()) {
            this.level.getChunk(pos.x(), pos.z());
        }
    }

    @Override
    public void ensureChunkQueuedForLoad(final long chunkKey) {
        this.level.getChunk(ChunkPos.getX(chunkKey), ChunkPos.getZ(chunkKey));
    }

    @Override
    public void processPendingLoads() {}

    @Override
    public void tick() {}

    @Override
    public void autoSave() {}

    @Override
    public void saveAll() {}

    @Override
    public void close() {}

    @Override
    public void close(final boolean save) {}

    @Override
    public boolean isLoaded(final UUID uuid) {
        return this.level.moonrise$getEntityLookup().get(uuid) != null;
    }

    @Override
    public LevelEntityGetter<Entity> getEntityGetter() {
        return this.level.moonrise$getEntityLookup();
    }

    @Override
    public boolean canPositionTick(final BlockPos pos) {
        return this.level.isPositionEntityTicking(pos);
    }

    @Override
    public boolean canPositionTick(final ChunkPos pos) {
        return this.level.isPositionEntityTicking(pos.getWorldPosition());
    }

    @Override
    public boolean areEntitiesLoaded(final long chunkKey) {
        return this.level.areEntitiesLoaded(chunkKey);
    }

    @Override
    public void dumpSections(final Writer output) throws IOException {}

    private static final class Visible extends EntityLookup<Entity> {
        private final ServerLevel level;

        private Visible(final ServerLevel level) {
            this.level = level;
        }

        @Override
        public <U extends Entity> void getEntities(final EntityTypeTest<Entity, U> type, final AbortableIterationConsumer<U> consumer) {
            this.level.moonrise$getEntityLookup().get(type, consumer);
        }

        @Override
        public Iterable<Entity> getAllEntities() {
            return this.level.moonrise$getEntityLookup().getAll();
        }

        @Override
        public @Nullable Entity getEntity(final int id) {
            return this.level.moonrise$getEntityLookup().get(id);
        }

        @Override
        public @Nullable Entity getEntity(final UUID id) {
            return this.level.moonrise$getEntityLookup().get(id);
        }

        @Override
        public int count() {
            return this.level.moonrise$getEntityLookup().getEntityCount();
        }
    }

    /** Only answers for single chunks. */
    private static final class LoadedChunks extends AbstractLong2ObjectMap<Visibility> {
        private final ServerLevel level;

        private LoadedChunks(final ServerLevel level) {
            this.level = level;
        }

        @Override
        public Visibility get(final long chunkKey) {
            return this.level.areEntitiesLoaded(chunkKey) ? Visibility.TICKING : Visibility.HIDDEN;
        }

        @Override
        public ObjectSet<Long2ObjectMap.Entry<Visibility>> long2ObjectEntrySet() {
            return ObjectSets.emptySet();
        }

        @Override
        public int size() {
            return 0;
        }
    }
}
