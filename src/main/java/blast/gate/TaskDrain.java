package blast.gate;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;

/** An executor whose tasks run on the thread that waits for their result, in place of the main thread of the server. */
public final class TaskDrain implements Executor {

    private static final Runnable WAKE_UP = () -> {};

    private final LinkedBlockingQueue<Runnable> tasks = new LinkedBlockingQueue<>();

    @Override
    public void execute(final Runnable task) {
        this.tasks.add(task);
    }

    public void runUntilDone(final CompletableFuture<?> result) {
        result.whenComplete((value, error) -> this.tasks.add(WAKE_UP));
        boolean interrupted = false;
        while (!result.isDone()) {
            try {
                this.tasks.take().run();
            } catch (final InterruptedException ex) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
