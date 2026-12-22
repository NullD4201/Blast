package blast.api;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import org.bukkit.block.data.BlockData;

/**
 * Changes many blocks without stopping the server. The chunks are loaded if necessary, each region changes its own blocks, and
 * no region spends more than a limited time per tick.
 *
 * <p>If blocks are changed several times, the last change counts. The builder must be used by one thread at a time.</p>
 */
public interface BlockBatch {

    BlockBatch set(int x, int y, int z, BlockData block);

    /** Fills everything between two corners, which are included. */
    BlockBatch fill(int x1, int y1, int z1, int x2, int y2, int z2, BlockData block);

    /** The time that all batches together may use in a tick of a region. 5 ms by default. */
    BlockBatch limit(Duration perTick);

    /** Updates blocks next to the changed ones, such as water and redstone. Off by default. */
    BlockBatch physics(boolean physics);

    /** Remembers the old blocks with their content, so that {@link Run#undo()} can be used. */
    BlockBatch undoable();

    /** Starts to change blocks. Later changes of this builder do not affect it. */
    Run start();

    interface Run {

        /** Completed when everything is done, or after it was cancelled. As for {@link RegionTasks}, a ticking thread must not wait. */
        CompletableFuture<Result> result();

        long done();

        long total();

        default double progress() {
            return this.total() == 0L ? 1.0 : (double) this.done() / this.total();
        }

        /** Stops soon. Blocks that were changed already stay. */
        void cancel();

        /**
         * Restores the old blocks. Changes that others made to them in the meantime are lost.
         *
         * @throws IllegalStateException if it is not {@link #undoable()}, still running, or was undone already
         */
        Run undo();
    }

    /** @param changed the number of blocks that are different now */
    record Result(long changed, boolean cancelled) {
    }
}
