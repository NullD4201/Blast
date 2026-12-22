package blast.chunk;

import blast.BlastConfig;
import ca.spottedleaf.moonrise.common.util.CoordinateUtils;
import it.unimi.dsi.fastutil.objects.Reference2LongOpenHashMap;

/**
 * 월드에 있는 플레이어들의 청크 위치를 보관하고, 가장 가까운 플레이어를 기준으로 생성 순서를 계산한다.
 *
 * <p>읽기는 모든 스레드에서 잠금 없이 할 수 있다.
 */
public final class NearestPlayers {
    /** 한 청크 멀어질 때마다 이 수만큼 나중에 등록된 작업과 같은 순서가 된다. */
    private static final long ORDER_PER_CHUNK = 64L;
    /** 이보다 먼 청크는 모두 같은 거리로 본다. 먼 작업이 끝없이 밀리는 것을 막는다. */
    private static final int MAX_DISTANCE = 64;

    private final Reference2LongOpenHashMap<Object> players = new Reference2LongOpenHashMap<>();
    private volatile long[] positions = new long[0];

    public synchronized void set(final Object player, final int chunkX, final int chunkZ) {
        this.players.put(player, CoordinateUtils.getChunkKey(chunkX, chunkZ));
        this.positions = this.players.values().toLongArray();
    }

    public synchronized void remove(final Object player) {
        this.players.removeLong(player);
        this.positions = this.players.values().toLongArray();
    }

    /** 거리만큼 뒤로 미룰 순서. 낮을수록 먼저 실행된다. */
    public long penalty(final int chunkX, final int chunkZ) {
        if (!BlastConfig.nearestPlayerFirst) {
            return 0L;
        }
        long nearest = (long)MAX_DISTANCE * MAX_DISTANCE;
        for (final long position : this.positions) {
            final long dx = CoordinateUtils.getChunkX(position) - (long)chunkX;
            final long dz = CoordinateUtils.getChunkZ(position) - (long)chunkZ;
            nearest = Math.min(nearest, dx * dx + dz * dz);
        }
        return (long)(Math.sqrt((double)nearest) * ORDER_PER_CHUNK);
    }

    /** 정사각형 범위 안에 플레이어가 두 명 이상 있는지 확인한다. */
    public boolean isShared(final int chunkX, final int chunkZ, final int radius) {
        int found = 0;
        for (final long position : this.positions) {
            if (Math.abs(CoordinateUtils.getChunkX(position) - chunkX) <= radius
                && Math.abs(CoordinateUtils.getChunkZ(position) - chunkZ) <= radius && ++found == 2) {
                return true;
            }
        }
        return false;
    }
}
