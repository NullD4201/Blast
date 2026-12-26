package org.bukkit.craftbukkit.scheduler;

import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.bukkit.plugin.Plugin;

class CraftFuture<T> extends CraftTask implements Future<T> {

    private final Callable<T> callable;
    private T value;
    private Throwable exception;

    CraftFuture(final Callable<T> callable, final Plugin plugin, final int id) {
        super(plugin, null, id, CraftTask.NO_REPEATING);
        this.callable = callable;
    }

    @Override
    public boolean cancel(final boolean mayInterruptIfRunning) {
        return this.cancel0();
    }

    @Override
    public boolean isDone() {
        final long period = this.getPeriod();
        return period != CraftTask.NO_REPEATING && period != CraftTask.PROCESS_FOR_FUTURE;
    }

    @Override
    public synchronized T get() throws CancellationException, InterruptedException, ExecutionException {
        while (!this.isDone()) {
            this.wait();
        }
        return this.result();
    }

    @Override
    public synchronized T get(final long timeout, final TimeUnit unit) throws InterruptedException, ExecutionException, TimeoutException {
        long remaining = unit.toNanos(timeout);
        final long deadline = System.nanoTime() + remaining;
        while (!this.isDone()) {
            if (remaining <= 0) {
                throw new TimeoutException();
            }
            TimeUnit.NANOSECONDS.timedWait(this, remaining);
            remaining = deadline - System.nanoTime();
        }
        return this.result();
    }

    private T result() throws ExecutionException {
        if (this.isCancelled()) {
            throw new CancellationException();
        }
        if (this.exception != null) {
            throw new ExecutionException(this.exception);
        }
        return this.value;
    }

    @Override
    public void run() {
        synchronized (this) {
            if (this.getPeriod() == CraftTask.CANCEL) {
                return;
            }
            this.setPeriod(CraftTask.PROCESS_FOR_FUTURE);
        }
        try {
            this.value = this.callable.call();
        } catch (final Throwable e) {
            this.exception = e;
            // Keep scheduler logging and ServerExceptionEvent for errors.
            if (e instanceof Error error) {
                throw error;
            }
        } finally {
            synchronized (this) {
                this.setPeriod(CraftTask.DONE_FOR_FUTURE);
                this.notifyAll();
            }
        }
    }

    @Override
    synchronized boolean cancel0() {
        if (this.getPeriod() != CraftTask.NO_REPEATING) {
            return false;
        }
        this.setPeriod(CraftTask.CANCEL);
        this.notifyAll();
        return true;
    }
}
