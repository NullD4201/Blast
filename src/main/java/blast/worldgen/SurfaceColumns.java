package blast.worldgen;

import java.util.Arrays;
import java.util.EnumSet;
import net.minecraft.util.BitStorage;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.BlockColumn;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.Palette;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.material.rule.RuleEvaluator;

/**
 * 표면 규칙을 적용할 때 쓰는 청크의 블록 종류표.
 *
 * <p>규칙은 블록이 공기인지, 유체인지, 그 밖의 블록인지만 구분한다. 블록마다 팔레트를 읽는 대신 청크 전체의 종류를 한 번에 읽어 둔다.
 */
public final class SurfaceColumns {
    public static final byte AIR = 0;
    public static final byte FLUID = 1;
    public static final byte STONE = 2;

    private static final ThreadLocal<SurfaceColumns> CACHE = ThreadLocal.withInitial(SurfaceColumns::new);

    /** (x << 4 | z) * height + y 순서이므로 한 열의 블록이 이어져 있다. */
    private byte[] kinds = new byte[0];
    private final int[] ids = new int[4096];
    private LevelChunkSection[] sections;
    private int minY;
    private int height;

    /** null 이면 블록을 바꿀 때 항상 청크의 메서드를 거친다. */
    private Heightmap[] heightmaps;
    private int x;
    private int z;
    private int column;
    private int unaffectedY;

    public static SurfaceColumns of(final ChunkAccess chunk) {
        final SurfaceColumns columns = CACHE.get();
        columns.read(chunk);
        return columns;
    }

    /** 스레드마다 하나씩 남는 객체이므로, 청크와 월드가 메모리에 남지 않도록 참조를 지운다. */
    public void release() {
        this.sections = null;
        this.heightmaps = null;
    }

    private static byte kind(final BlockState state) {
        return state.isAir() ? AIR : state.getFluidState().isEmpty() ? STONE : FLUID;
    }

    private void read(final ChunkAccess chunk) {
        this.sections = chunk.getSections();
        this.minY = chunk.getMinY();
        this.height = this.sections.length << 4;
        if (this.kinds.length < this.height << 8) {
            this.kinds = new byte[this.height << 8];
        } else {
            Arrays.fill(this.kinds, 0, this.height << 8, AIR);
        }
        this.heightmaps = heightmaps(chunk);
        for (int i = 0; i < this.sections.length; i++) {
            this.readSection(this.sections[i], i << 4);
        }
    }

    private void readSection(final LevelChunkSection section, final int baseY) {
        final PalettedContainer.Data<BlockState> data = section.states.data;
        final BitStorage storage = data.storage();
        final Palette<BlockState> palette = data.palette();
        if (storage.getBits() == 0) {
            final byte kind = kind(palette.valueFor(0));
            if (kind != AIR) {
                for (int column = 0; column < 256; column++) {
                    final int start = column * this.height + baseY;
                    Arrays.fill(this.kinds, start, start + 16, kind);
                }
            }
            return;
        }
        final byte[] kindById = storage.getBits() <= 8 ? new byte[palette.getSize()] : null;
        if (kindById != null) {
            for (int id = 0; id < kindById.length; id++) {
                kindById[id] = kind(palette.valueFor(id));
            }
        }
        storage.unpack(this.ids);
        for (int index = 0; index < 4096; index++) {
            final int id = this.ids[index];
            final byte kind = kindById != null ? kindById[id] : kind(palette.valueFor(id));
            if (kind != AIR) { // index = y << 8 | z << 4 | x
                this.kinds[((index & 15) << 4 | index >> 4 & 15) * this.height + baseY + (index >> 8)] = kind;
            }
        }
    }

    /** 규칙을 적용하기 전에 청크의 블록을 직접 바꿨으면 그 열을 다시 읽는다. */
    public void readColumn(final int x, final int z) {
        final int column = (x << 4 | z) * this.height;
        for (int y = 0; y < this.height; y++) {
            this.kinds[column + y] = kind(this.sections[y >> 4].getBlockState(x, y & 15, z));
        }
    }

    /** 생성 중인 청크에서 블록을 바꾸면 갱신해야 하는 높이맵. 높이맵 외에 다른 처리도 필요하면 null. */
    private static Heightmap[] heightmaps(final ChunkAccess chunk) {
        if (chunk.getClass() != ProtoChunk.class || chunk.getPersistedStatus().isOrAfter(ChunkStatus.INITIALIZE_LIGHT)) {
            return null;
        }
        final EnumSet<Heightmap.Types> types = chunk.getPersistedStatus().heightmapsAfter();
        final Heightmap[] heightmaps = new Heightmap[types.size()];
        int i = 0;
        for (final Heightmap.Types type : types) {
            if (!chunk.hasPrimedHeightmap(type)) {
                return null;
            }
            heightmaps[i++] = chunk.getOrCreateHeightmapUnprimed(type);
        }
        return heightmaps;
    }

    public int sections() {
        return this.sections.length;
    }

    /** 청크의 위쪽은 공기뿐이므로 규칙이 쓰이지 않는다. */
    public RuleEvaluator rule(final RuleEvaluator[] rules, final int y) {
        final int section = (y - this.minY) >> 4;
        return section >= 0 && section < rules.length ? rules[section] : RuleEvaluator.BLAST_NOTHING;
    }

    public void startColumn(final int x, final int z) {
        this.x = x;
        this.z = z;
        this.column = (x << 4 | z) * this.height;
        this.findUnaffectedY();
    }

    /** 이 높이 이하의 블록은 바꿔도 높이맵이 변하지 않는다({@link Heightmap#update} 의 첫 조건). */
    private void findUnaffectedY() {
        if (this.heightmaps == null) {
            this.unaffectedY = Integer.MIN_VALUE;
            return;
        }
        int lowest = Integer.MAX_VALUE;
        for (final Heightmap heightmap : this.heightmaps) {
            lowest = Math.min(lowest, heightmap.getFirstAvailable(this.x, this.z) - 2);
        }
        this.unaffectedY = lowest;
    }

    public byte kind(final int y) {
        final int index = y - this.minY;
        return index >= 0 && index < this.height ? this.kinds[this.column + index] : AIR;
    }

    /** 이 열의 STONE 블록을 바꾼다. 이미 지나간 높이이므로 종류표는 갱신하지 않는다. */
    public void set(final BlockColumn column, final int y, final BlockState state) {
        if (y <= this.unaffectedY && state.getFluidState().isEmpty()) {
            final int index = y - this.minY;
            this.sections[index >> 4].setBlockState(this.x, index & 15, this.z, state, false);
        } else {
            column.setBlock(y, state);
            this.findUnaffectedY();
        }
    }
}
