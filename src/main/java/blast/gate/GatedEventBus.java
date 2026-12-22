package blast.gate;

import ca.spottedleaf.moonrise.common.util.TickThread;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.jodah.typetools.TypeResolver;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;

/** Runs the listeners of mods that do not support regions through the compatibility gate. */
public final class GatedEventBus implements IEventBus {

    private final IEventBus bus;
    /** Listeners added in place of the ones that mods know, to be able to remove them. */
    private final Map<Object, List<Object>> replacements = new ConcurrentHashMap<>();

    public GatedEventBus(final IEventBus bus) {
        this.bus = bus;
    }

    private static <T extends Event> Consumer<T> gate(final GateOwner owner, final Consumer<T> listener) {
        return event -> {
            // other threads must not wait for the gate, because its holder may be waiting for them, for example while reloading
            final blast.impl.CauseNode cause = blast.impl.Causes.enter(owner);
            try {
                if (owner.parallel() || !TickThread.isTickThread()) {
                    listener.accept(event);
                    return;
                }
                CompatGate.enter(owner);
                try {
                    listener.accept(event);
                } finally {
                    CompatGate.exit();
                }
            } finally {
                blast.impl.Causes.restore(cause);
            }
        };
    }

    @Override
    @SuppressWarnings("unchecked")
    public void register(final Object target) {
        final Class<?> type = target instanceof Class<?> clazz ? clazz : target.getClass();
        final GateOwner owner = GateOwners.of(type);
        if (owner == GateOwner.PLATFORM) {
            this.bus.register(target);
            return;
        }
        if (this.replacements.containsKey(target)) {
            return;
        }
        // let the bus check the class, and then replace its listeners
        this.bus.register(target);
        this.bus.unregister(target);

        final List<Object> added = new ArrayList<>();
        for (final Method method : type.getMethods()) {
            final SubscribeEvent subscribe = method.getAnnotation(SubscribeEvent.class);
            if (subscribe == null || Modifier.isStatic(method.getModifiers()) != (target == type)) {
                continue;
            }
            final MethodHandle handle;
            try {
                method.setAccessible(true);
                final MethodHandle found = MethodHandles.lookup().unreflect(method);
                handle = target == type ? found : found.bindTo(target);
            } catch (final IllegalAccessException ex) {
                throw new IllegalArgumentException("Cannot access event listener " + method, ex);
            }
            final MethodHandle invoker = handle.asType(java.lang.invoke.MethodType.methodType(void.class, Event.class));
            final Consumer<Event> listener = gate(owner, event -> {
                try {
                    invoker.invokeExact(event);
                } catch (final Throwable thr) {
                    com.destroystokyo.paper.util.SneakyThrow.sneaky(thr);
                }
            });
            this.bus.addListener(subscribe.priority(), subscribe.receiveCanceled(), (Class<Event>)method.getParameterTypes()[0], listener);
            added.add(listener);
        }
        this.replacements.put(target, added);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Event> Class<T> eventType(final Consumer<T> listener) {
        final Class<?> type = TypeResolver.resolveRawArgument(Consumer.class, listener.getClass());
        if (type == TypeResolver.Unknown.class) {
            throw new IllegalStateException("Failed to resolve consumer event type: " + listener);
        }
        return (Class<T>)type;
    }

    @Override
    public <T extends Event> void addListener(final Consumer<T> listener) {
        this.addListener(EventPriority.NORMAL, false, eventType(listener), listener);
    }

    @Override
    public <T extends Event> void addListener(final Class<T> type, final Consumer<T> listener) {
        this.addListener(EventPriority.NORMAL, false, type, listener);
    }

    @Override
    public <T extends Event> void addListener(final EventPriority priority, final Consumer<T> listener) {
        this.addListener(priority, false, eventType(listener), listener);
    }

    @Override
    public <T extends Event> void addListener(final EventPriority priority, final Class<T> type, final Consumer<T> listener) {
        this.addListener(priority, false, type, listener);
    }

    @Override
    public <T extends Event> void addListener(final EventPriority priority, final boolean receiveCanceled, final Consumer<T> listener) {
        this.addListener(priority, receiveCanceled, eventType(listener), listener);
    }

    @Override
    public <T extends Event> void addListener(final boolean receiveCanceled, final Consumer<T> listener) {
        this.addListener(EventPriority.NORMAL, receiveCanceled, eventType(listener), listener);
    }

    @Override
    public <T extends Event> void addListener(final boolean receiveCanceled, final Class<T> type, final Consumer<T> listener) {
        this.addListener(EventPriority.NORMAL, receiveCanceled, type, listener);
    }

    @Override
    public <T extends Event> void addListener(final EventPriority priority, final boolean receiveCanceled, final Class<T> type, final Consumer<T> listener) {
        final GateOwner owner = GateOwners.of(listener.getClass());
        if (owner == GateOwner.PLATFORM) {
            this.bus.addListener(priority, receiveCanceled, type, listener);
            return;
        }
        final Consumer<T> gated = gate(owner, listener);
        this.bus.addListener(priority, receiveCanceled, type, gated);
        this.replacements.computeIfAbsent(listener, key -> java.util.Collections.synchronizedList(new ArrayList<>())).add(gated);
    }

    @Override
    public void unregister(final Object target) {
        final List<Object> added = this.replacements.remove(target);
        if (added == null) {
            this.bus.unregister(target);
        } else {
            added.forEach(this.bus::unregister);
        }
    }

    @Override
    public <T extends Event> T post(final T event) {
        return this.bus.post(event);
    }

    @Override
    public <T extends Event> T post(final EventPriority phase, final T event) {
        return this.bus.post(phase, event);
    }

    @Override
    public void start() {
        this.bus.start();
    }
}
