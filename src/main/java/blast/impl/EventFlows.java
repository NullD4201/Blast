package blast.impl;

import blast.api.EventCause;
import blast.api.EventFlow;
import blast.api.Registration;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.jspecify.annotations.Nullable;

record EventFlows<E extends Event>(
    Owner owner, Class<E> type, EventPriority eventPriority, boolean ignoresCancelled, Predicate<E> condition, int count, @Nullable Duration time
) implements EventFlow<E> {

    static <E extends Event> EventFlows<E> of(final Owner owner, final Class<E> type) {
        return new EventFlows<>(owner, Objects.requireNonNull(type, "event"), EventPriority.NORMAL, false, event -> true, 0, null);
    }

    @Override
    public EventFlow<E> priority(final EventPriority priority) {
        return new EventFlows<>(this.owner, this.type, Objects.requireNonNull(priority, "priority"), this.ignoresCancelled, this.condition, this.count, this.time);
    }

    @Override
    public EventFlow<E> ignoreCancelled() {
        return new EventFlows<>(this.owner, this.type, this.eventPriority, true, this.condition, this.count, this.time);
    }

    @Override
    public EventFlow<E> where(final Predicate<? super E> condition) {
        Objects.requireNonNull(condition, "condition");
        return new EventFlows<>(this.owner, this.type, this.eventPriority, this.ignoresCancelled, this.condition.and(condition), this.count, this.time);
    }

    @Override
    public EventFlow<E> cause(final Predicate<EventCause> condition) {
        Objects.requireNonNull(condition, "condition");
        return this.where(event -> condition.test(EventCause.current()));
    }

    @Override
    public EventFlow<E> limit(final int count) {
        if (count < 1) {
            throw new IllegalArgumentException("The limit has to be at least 1");
        }
        return new EventFlows<>(this.owner, this.type, this.eventPriority, this.ignoresCancelled, this.condition, count, this.time);
    }

    @Override
    public EventFlow<E> expire(final Duration time) {
        if (time.isNegative() || time.isZero()) {
            throw new IllegalArgumentException("The time has to be positive");
        }
        return new EventFlows<>(this.owner, this.type, this.eventPriority, this.ignoresCancelled, this.condition, this.count, time);
    }

    @Override
    public Registration run(final Consumer<? super E> handler) {
        Objects.requireNonNull(handler, "handler");
        return this.start(handler, () -> { }, () -> { });
    }

    private Registration start(final Consumer<? super E> handler, final Runnable expired, final Runnable cancelled) {
        final Listener listener = new Listener() { };
        final AtomicBoolean active = new AtomicBoolean(true);
        final AtomicInteger remaining = new AtomicInteger(this.count);
        final long end = this.time == null ? 0L : System.nanoTime() + this.time.toNanos();
        final Registration[] registration = new Registration[1];
        final ScheduledTask[] timer = new ScheduledTask[1];
        registration[0] = this.owner.register(() -> {
            active.set(false);
            HandlerList.unregisterAll(listener);
            synchronized (timer) {
                if (timer[0] != null) {
                    timer[0].cancel();
                }
            }
            cancelled.run();
        });
        final Consumer<E> receive = event -> {
            // several regions can call the event at the same time
            if (!active.get() || this.time != null && System.nanoTime() - end >= 0L || !this.condition.test(event)) {
                return;
            }
            if (this.count > 0) {
                final int left = remaining.decrementAndGet();
                if (left < 0) {
                    return;
                }
                if (left == 0) {
                    try {
                        handler.accept(event);
                    } finally {
                        registration[0].cancel();
                    }
                    return;
                }
            }
            handler.accept(event);
        };
        try {
            Bukkit.getPluginManager().registerEvent(this.type, listener, this.eventPriority, (ignored, event) -> {
                if (!this.type.isInstance(event)) {
                    return; // listeners of a class receive events of its other subclasses as well
                }
                if (this.owner.plugin != null) {
                    receive.accept(this.type.cast(event)); // called for the plugin already
                } else {
                    this.owner.run(() -> receive.accept(this.type.cast(event)));
                }
            }, this.owner.plugin != null ? this.owner.plugin : Tasks.INTERNAL, this.ignoresCancelled);
        } catch (final RuntimeException ex) {
            registration[0].cancel();
            throw ex;
        }
        if (this.time != null) {
            synchronized (timer) {
                timer[0] = Bukkit.getAsyncScheduler().runDelayed(Tasks.INTERNAL, task -> {
                    if (active.get()) {
                        expired.run();
                        registration[0].cancel();
                    }
                }, this.time.toNanos(), TimeUnit.NANOSECONDS);
            }
        }
        if (!active.get()) { // it ended before the listener or the timer existed
            HandlerList.unregisterAll(listener);
            synchronized (timer) {
                if (timer[0] != null) {
                    timer[0].cancel();
                }
            }
        }
        return registration[0];
    }

    @Override
    public CompletableFuture<E> next() {
        final Registration[] registration = new Registration[1];
        final RegionFuture<E> future = new RegionFuture<>() {
            @Override
            public boolean cancel(final boolean mayInterruptIfRunning) {
                final boolean result = super.cancel(mayInterruptIfRunning);
                if (result && registration[0] != null) {
                    registration[0].cancel();
                }
                return result;
            }
        };
        registration[0] = ((EventFlows<E>) this.limit(1)).start(future::complete, () -> this.owner.run(
            () -> future.completeExceptionally(new TimeoutException("No " + this.type.getSimpleName() + " within " + this.time))
        ), () -> future.cancel(false));
        return future;
    }
}
