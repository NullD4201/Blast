package blast.compat;

import it.unimi.dsi.fastutil.ints.AbstractInt2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.world.entity.Entity;
import org.jspecify.annotations.Nullable;

/** The entities that are tracked in a level. Each entity stores its tracker itself, but mods look them up here. */
public final class TrackedEntityMap extends AbstractInt2ObjectMap<ChunkMap.TrackedEntity> {

    private final ChunkMap chunkMap;

    public TrackedEntityMap(final ChunkMap chunkMap) {
        this.chunkMap = chunkMap;
    }

    @Override
    public ChunkMap.@Nullable TrackedEntity get(final int id) {
        final Entity entity = this.chunkMap.level.moonrise$getEntityLookup().get(id);
        return entity == null ? null : entity.moonrise$getTrackedEntity();
    }

    @Override
    public boolean containsKey(final int id) {
        return this.get(id) != null;
    }

    @Override
    public int size() {
        return this.int2ObjectEntrySet().size();
    }

    /** A copy, because other regions change their entities at the same time. */
    @Override
    public ObjectSet<Int2ObjectMap.Entry<ChunkMap.TrackedEntity>> int2ObjectEntrySet() {
        final Int2ObjectOpenHashMap<ChunkMap.TrackedEntity> copy = new Int2ObjectOpenHashMap<>();
        for (final Entity entity : this.chunkMap.level.moonrise$getEntityLookup().getAllCopy()) {
            final ChunkMap.TrackedEntity tracked = entity == null ? null : entity.moonrise$getTrackedEntity();
            if (tracked != null) {
                copy.put(entity.getId(), tracked);
            }
        }
        return copy.int2ObjectEntrySet();
    }
}
