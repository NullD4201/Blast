package blast.impl;

import ca.spottedleaf.moonrise.common.util.TickThread;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** A result from another region. A ticking thread must not wait for it, because the other region may wait for this one. */
class RegionFuture<T> extends CompletableFuture<T> {

    @Override
    public <U> CompletableFuture<U> newIncompleteFuture() {
        return new RegionFuture<>();
    }

    private void checkWait() {
        if (!this.isDone() && TickThread.isTickThread()) {
            throw new IllegalStateException("A thread that ticks a region must not wait for the result of another region. Use thenAccept or thenCompose instead of join or get");
        }
    }

    @Override
    public T join() {
        this.checkWait();
        return super.join();
    }

    @Override
    public T get() throws InterruptedException, ExecutionException {
        this.checkWait();
        return super.get();
    }

    @Override
    public T get(final long timeout, final TimeUnit unit) throws InterruptedException, ExecutionException, TimeoutException {
        this.checkWait();
        return super.get(timeout, unit);
    }
}
