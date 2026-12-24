package blast.worldgen;

import java.util.Arrays;

/** 광맥 하나를 놓는 동안 쓰는 배열. 청크마다 수백 번 할당하지 않도록 스레드마다 하나를 다시 쓴다. */
public final class OreScratch {
    private static final ThreadLocal<OreScratch> CACHE = ThreadLocal.withInitial(OreScratch::new);

    private long[] tested = new long[256];
    private boolean inUse;

    /** 광맥을 놓는 중에 다른 광맥을 놓는 모드가 있을 수 있으므로, 이미 쓰는 중이면 새로 만든다. */
    public static OreScratch acquire(final int bits) {
        OreScratch scratch = CACHE.get();
        if (scratch.inUse) {
            scratch = new OreScratch();
        }
        scratch.inUse = true;
        final int words = (bits >> 6) + 1;
        if (scratch.tested.length < words) {
            scratch.tested = new long[words];
        } else {
            Arrays.fill(scratch.tested, 0L);
        }
        return scratch;
    }

    /** 처음 확인하는 위치이면 true. */
    public boolean test(final int index) {
        final int word = index >> 6;
        if (word >= this.tested.length) {
            this.tested = Arrays.copyOf(this.tested, Math.max(word + 1, this.tested.length * 2));
        }
        final long bit = 1L << index;
        if ((this.tested[word] & bit) != 0L) {
            return false;
        }
        this.tested[word] |= bit;
        return true;
    }

    public void release() {
        this.inUse = false;
    }
}
