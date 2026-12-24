package blast.worldgen;

import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;

/** 비어 있는 청크를 지형 밀도로 채운다. 블록을 섹션 단위로 모아 한 번에 쓰며, 결과는 바닐라의 {@code doFill} 과 같다. */
public final class TerrainWriter {
    /** 이 단계에는 기본 블록과 대수층의 유체만 나오므로 실제로는 몇 종류뿐이다. */
    private static final int MAX_STATES = 127;
    private static final ThreadLocal<TerrainWriter> CACHE = ThreadLocal.withInitial(TerrainWriter::new);

    /** 섹션 << 12 | y << 8 | z << 4 | x 순서로 {@link #states} 의 번호를 담는다. 0 은 공기. */
    private byte[] blocks = new byte[0];
    private final BlockState[] states = new BlockState[MAX_STATES];
    private int stateCount;

    /** 청크에 이미 블록이 있거나 섹션 경계가 맞지 않으면 false. 이때는 바닐라 방식으로 채워야 한다. */
    public static boolean canFill(final ChunkAccess chunk, final DensityVolume volume) {
        if (volume.sizeX() != 16 || volume.sizeZ() != 16 || volume.stepBlockX() != 1 || volume.stepBlockY() != 1 || volume.stepBlockZ() != 1
            || (volume.minBlockX() & 15) != 0 || (volume.minBlockZ() & 15) != 0 || (volume.minBlockY() & 15) != 0 || (volume.sizeY() & 15) != 0) {
            return false;
        }
        for (final LevelChunkSection section : chunk.getSections()) {
            if (!section.hasOnlyAir()) {
                return false;
            }
        }
        return true;
    }

    public static void fill(
        final ChunkAccess chunk, final DensityVolume volume, final ScopedDensityBuffer densities, final Aquifer aquifer,
        final BlockState defaultBlock, final Heightmap oceanFloor, final Heightmap worldSurface
    ) {
        final TerrainWriter writer = CACHE.get();
        final int size = volume.sizeY() << 8;
        if (writer.blocks.length < size) {
            writer.blocks = new byte[size];
        } else {
            Arrays.fill(writer.blocks, 0, size, (byte)0);
        }
        writer.states[0] = Blocks.AIR.defaultBlockState();
        writer.stateCount = 1;
        writer.computeBlocks(chunk, volume, densities, aquifer, defaultBlock, oceanFloor, worldSurface);
        writer.writeSections(chunk, volume);
        Arrays.fill(writer.states, null);
    }

    private void computeBlocks(
        final ChunkAccess chunk, final DensityVolume volume, final ScopedDensityBuffer densities, final Aquifer aquifer,
        final BlockState defaultBlock, final Heightmap oceanFloor, final Heightmap worldSurface
    ) {
        final byte[] blocks = this.blocks;
        final BlockState air = this.states[0];
        final byte defaultId = this.idFor(defaultBlock);
        // 바닐라의 대수층은 밀도가 0 보다 크면 위치를 보지 않고 null 을 돌려준다
        final boolean vanillaAquifer = aquifer.getClass().getNestHost() == Aquifer.class;
        final var isOceanFloor = Heightmap.Types.OCEAN_FLOOR_WG.isOpaque();
        final var isSurface = Heightmap.Types.WORLD_SURFACE_WG.isOpaque();
        final BlockPos.MutableBlockPos blockPos = new BlockPos.MutableBlockPos();
        BlockState lastState = defaultBlock;
        byte lastId = defaultId;

        for (int z = 0; z < 16; z++) {
            final int blockZ = volume.blockZ(z);
            for (int x = 0; x < 16; x++) {
                final int blockX = volume.blockX(x);
                final int column = volume.indexUnchecked(x, 0, z);
                final int horizontal = z << 4 | x;
                boolean oceanFloorFound = false;
                boolean surfaceFound = false;
                for (int y = volume.sizeY() - 1; y >= 0; y--) {
                    final float density = densities.get(column + y);
                    final BlockState state;
                    final byte id;
                    final boolean solid = density > 0.0F && vanillaAquifer;
                    if (solid) {
                        state = defaultBlock;
                        id = defaultId;
                    } else {
                        final BlockState fluid = aquifer.computeSubstance(blockX, volume.blockY(y), blockZ, density);
                        state = fluid == null ? defaultBlock : fluid;
                        if (state != lastState) {
                            lastId = this.idFor(state);
                            lastState = state;
                        }
                        id = lastId;
                    }
                    if (state == air) {
                        continue;
                    }
                    blocks[y << 8 | horizontal] = id;
                    // 해당하는 블록을 찾은 뒤에는 그 아래의 블록이 높이맵을 바꾸지 않는다
                    if (!surfaceFound && isSurface.test(state)) {
                        worldSurface.update(x, volume.blockY(y), z, state);
                        surfaceFound = true;
                    }
                    if (!oceanFloorFound && isOceanFloor.test(state)) {
                        oceanFloor.update(x, volume.blockY(y), z, state);
                        oceanFloorFound = true;
                    }
                    if (!solid && aquifer.shouldScheduleFluidUpdate() && !state.getFluidState().isEmpty()) {
                        chunk.markPosForPostProcessing(blockPos.set(blockX, volume.blockY(y), blockZ));
                    }
                }
            }
        }
    }

    private byte idFor(final BlockState state) {
        for (int i = 0; i < this.stateCount; i++) {
            if (this.states[i] == state) {
                return (byte)i;
            }
        }
        if (this.stateCount == MAX_STATES) {
            throw new IllegalStateException("Too many different blocks in the base terrain");
        }
        this.states[this.stateCount] = state;
        return (byte)this.stateCount++;
    }

    private void writeSections(final ChunkAccess chunk, final DensityVolume volume) {
        final byte[] blocks = this.blocks;
        final int[] counts = new int[this.stateCount];
        final BlockState[] used = new BlockState[this.stateCount];
        final byte[] remap = new byte[this.stateCount];
        final int firstSection = chunk.getSectionIndex(volume.minBlockY());
        for (int section = 0; section < volume.sizeY() >> 4; section++) {
            final int start = section << 12;
            Arrays.fill(counts, 0);
            for (int i = start; i < start + 4096; i++) {
                counts[blocks[i]]++;
            }
            if (counts[0] == 4096) {
                continue;
            }
            int usedCount = 0;
            for (int id = 0; id < counts.length; id++) {
                if (counts[id] != 0) {
                    remap[id] = (byte)usedCount;
                    used[usedCount++] = this.states[id];
                }
            }
            if (usedCount != counts.length) {
                for (int i = start; i < start + 4096; i++) {
                    blocks[i] = remap[blocks[i]];
                }
            }
            chunk.getSection(firstSection + section).blast$fill(blocks, start, used, usedCount);
        }
    }
}
