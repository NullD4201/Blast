package blast.impl;

import blast.api.MobAI;
import blast.api.MobBehavior;
import blast.api.PathKind;
import blast.api.Registration;
import blast.gate.CompatGate;
import com.destroystokyo.paper.entity.ai.Goal;
import com.destroystokyo.paper.entity.ai.GoalType;
import com.destroystokyo.paper.entity.ai.PaperCustomGoal;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.ai.behavior.BlockPosTracker;
import net.minecraft.world.entity.ai.behavior.EntityTracker;
import net.minecraft.world.entity.ai.behavior.PositionTracker;
import net.minecraft.world.entity.ai.goal.GoalSelector;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.ai.sensing.Sensor;
import net.minecraft.world.entity.ai.sensing.SensorType;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.damage.CraftDamageSource;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.craftbukkit.entity.CraftMob;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.craftbukkit.util.CraftLocation;
import org.bukkit.craftbukkit.util.CraftNamespacedKey;
import org.jspecify.annotations.Nullable;

/** The behaviour of one mob, seen by one plugin or mod. */
public final class MobAIs implements MobAI {

    private final Owner owner;
    private final CraftMob mob;

    MobAIs(final Owner owner, final CraftMob mob) {
        this.owner = owner;
        this.mob = mob;
    }

    /** What was added to a mob. Only used in the region of the mob, except for the list of operators. */
    public static final class State {
        private final List<PathOperator> paths = new CopyOnWriteArrayList<>();
        private final Map<net.minecraft.world.entity.ai.goal.Goal, Owner> goals = new HashMap<>();
        private final Map<BehaviorControl<?>, Owner> behaviors = new HashMap<>();
    }

    private record PathOperator(Owner owner, UnaryOperator<List<Location>> operator) {}

    private static State state(final Mob mob) {
        State state = mob.blast$ai;
        if (state == null) {
            synchronized (MobAIs.class) {
                state = mob.blast$ai;
                if (state == null) {
                    mob.blast$ai = state = new State();
                }
            }
        }
        return state;
    }

    /** The mob, for methods that return something. */
    private Mob owned() {
        final Mob handle = (Mob) this.mob.getHandleRaw();
        CompatGate.require(handle, "The behaviour of a mob can only be read in the region of the mob");
        return handle;
    }

    /**
     * Changes the mob now if this is its region. Lists of goals and behaviours must not be changed while the mob goes through them,
     * so that happens in the next tick if one of them makes the change.
     */
    private void change(final Consumer<Mob> change) {
        this.owner.checkEnabled();
        change(this.mob, change);
    }

    private static void change(final CraftMob mob, final Consumer<Mob> change) {
        final Consumer<Entity> run = handle -> change.accept((Mob) handle);
        final Mob handle = (Mob) mob.getHandleRaw();
        if (ca.spottedleaf.moonrise.common.util.TickThread.isTickThreadFor(handle)
            && (handle.goalSelector.blast$isTicking() || handle.targetSelector.blast$isTicking() || handle.getBrain().blast$isTicking())) {
            mob.taskScheduler.schedule(run, null, 1L);
        } else {
            mob.taskScheduler.scheduleOrExecute(run);
        }
    }

    static void removeAll(final Mob mob, final Owner owner) {
        final State state = mob.blast$ai;
        if (state == null) {
            return;
        }
        state.paths.removeIf(operator -> operator.owner == owner);
        change((CraftMob) mob.getBukkitEntity(), handle -> {
            state.goals.entrySet().removeIf(entry -> {
                if (entry.getValue() != owner) {
                    return false;
                }
                handle.goalSelector.removeGoal(entry.getKey());
                handle.targetSelector.removeGoal(entry.getKey());
                return true;
            });
            if (state.behaviors.containsValue(owner)) {
                removeBehaviors(handle, info -> state.behaviors.get(info.handle()) == owner);
            }
        });
    }

    private static NamespacedKey key(final Registry<?> registry, final Object value) {
        @SuppressWarnings("unchecked")
        final var id = ((Registry<Object>) registry).getKey(value);
        return CraftNamespacedKey.fromMinecraft(Objects.requireNonNull(id, "Not registered"));
    }

    private static <T> T find(final Registry<T> registry, final NamespacedKey key) {
        return registry.getOptional(CraftNamespacedKey.toMinecraft(key))
            .orElseThrow(() -> new IllegalArgumentException("Unknown key " + key + " in " + registry.key().identifier()));
    }

    // ---------------------------------------------------------------- goals

    private static String name(final net.minecraft.world.entity.ai.goal.Goal goal) {
        return goal instanceof final PaperCustomGoal<?> custom ? custom.getHandle().getClass().getName() : goal.getClass().getName();
    }

    private static GoalInfo info(final WrappedGoal goal, final boolean target) {
        final Object handle = goal.getGoal() instanceof final PaperCustomGoal<?> custom ? custom.getHandle() : goal.getGoal();
        return new GoalInfo(name(goal.getGoal()), goal.getPriority(), target, goal.isRunning(), handle);
    }

    private static List<GoalInfo> goals(final Mob mob) {
        final List<GoalInfo> goals = new ArrayList<>();
        mob.goalSelector.getAvailableGoals().forEach(goal -> goals.add(info(goal, false)));
        mob.targetSelector.getAvailableGoals().forEach(goal -> goals.add(info(goal, true)));
        return goals;
    }

    @Override
    public List<GoalInfo> goals() {
        return List.copyOf(goals(this.owned()));
    }

    @Override
    public <T extends org.bukkit.entity.Mob> void addGoal(final int priority, final Goal<T> goal) {
        Objects.requireNonNull(goal, "goal");
        this.change(handle -> this.addGoal(handle, priority, goal));
    }

    private void addGoal(final Mob handle, final int priority, final Goal<?> goal) {
        final PaperCustomGoal<?> custom = new PaperCustomGoal<>(goal);
        final boolean target = goal.getTypes().size() == 1 && goal.getTypes().contains(GoalType.TARGET);
        state(handle).goals.put(custom, this.owner);
        this.owner.mobs.add(handle);
        (target ? handle.targetSelector : handle.goalSelector).addGoal(priority, custom);
    }

    private static Optional<GoalInfo> removeGoals(final Mob handle, final Predicate<GoalInfo> filter) {
        GoalInfo first = null;
        for (final boolean target : new boolean[] {false, true}) {
            final GoalSelector selector = target ? handle.targetSelector : handle.goalSelector;
            final Set<net.minecraft.world.entity.ai.goal.Goal> removed = new HashSet<>();
            for (final WrappedGoal goal : selector.getAvailableGoals()) {
                final GoalInfo info = info(goal, target);
                if (filter.test(info)) {
                    removed.add(goal.getGoal());
                    first = first == null || info.priority() < first.priority() ? info : first;
                }
            }
            if (!removed.isEmpty()) {
                selector.removeAllGoals(removed::contains);
                if (handle.blast$ai != null) {
                    handle.blast$ai.goals.keySet().removeAll(removed);
                }
            }
        }
        return Optional.ofNullable(first);
    }

    @Override
    public void removeGoals(final Predicate<GoalInfo> filter) {
        this.change(handle -> this.owner.run(() -> removeGoals(handle, filter)));
    }

    @Override
    public <T extends org.bukkit.entity.Mob> void replaceGoal(final Predicate<GoalInfo> filter, final Goal<T> goal) {
        Objects.requireNonNull(goal, "goal");
        this.change(handle -> this.owner.run(() -> removeGoals(handle, filter).ifPresent(first -> this.addGoal(handle, first.priority(), goal))));
    }

    // ---------------------------------------------------------------- brain

    @SuppressWarnings("unchecked")
    private static Brain<LivingEntity> brain(final Mob mob) {
        return (Brain<LivingEntity>) mob.getBrain();
    }

    @Override
    public boolean hasBrain() {
        return !brain(this.owned()).blast$behaviors().isEmpty();
    }

    @Override
    public Set<NamespacedKey> activeActivities() {
        final Set<NamespacedKey> activities = new LinkedHashSet<>();
        brain(this.owned()).getActiveActivities().forEach(activity -> activities.add(key(BuiltInRegistries.ACTIVITY, activity)));
        return activities;
    }

    @Override
    public void activate(final NamespacedKey activity) {
        final Activity found = find(BuiltInRegistries.ACTIVITY, activity);
        this.change(handle -> brain(handle).setActiveActivityIfPossible(found));
    }

    private static List<BehaviorInfo> behaviors(final Mob mob) {
        final List<BehaviorInfo> result = new ArrayList<>();
        brain(mob).blast$behaviors().forEach((priority, activities) -> activities.forEach((activity, behaviors) -> behaviors.forEach(behavior ->
            result.add(new BehaviorInfo(behavior.debugString(), key(BuiltInRegistries.ACTIVITY, activity), priority,
                behavior.getStatus() == Behavior.Status.RUNNING, behavior)))));
        return result;
    }

    @Override
    public List<BehaviorInfo> behaviors() {
        return List.copyOf(behaviors(this.owned()));
    }

    @Override
    public void addBehavior(final NamespacedKey activity, final int priority, final MobBehavior behavior) {
        Objects.requireNonNull(behavior, "behavior");
        final Activity found = find(BuiltInRegistries.ACTIVITY, activity);
        this.change(handle -> {
            final CustomBehavior custom = new CustomBehavior(this.owner, behavior);
            state(handle).behaviors.put(custom, this.owner);
            this.owner.mobs.add(handle);
            final Brain<LivingEntity> brain = brain(handle);
            brain.blast$behaviors().computeIfAbsent(priority, key -> new HashMap<>()).computeIfAbsent(found, key -> new LinkedHashSet<>()).add(custom);
        });
    }

    private static void removeBehaviors(final Mob handle, final Predicate<BehaviorInfo> filter) {
        final Set<Object> removed = new HashSet<>();
        for (final BehaviorInfo info : behaviors(handle)) {
            if (filter.test(info)) {
                final var activities = brain(handle).blast$behaviors().get(info.priority());
                final Activity activity = find(BuiltInRegistries.ACTIVITY, info.activity());
                @SuppressWarnings("unchecked")
                final BehaviorControl<LivingEntity> behavior = (BehaviorControl<LivingEntity>) info.handle();
                if (behavior.getStatus() == Behavior.Status.RUNNING) {
                    behavior.doStop((ServerLevel) handle.level(), handle, handle.level().getGameTime());
                }
                activities.get(activity).remove(behavior);
                removed.add(behavior);
            }
        }
        if (handle.blast$ai != null) {
            handle.blast$ai.behaviors.keySet().removeAll(removed);
        }
    }

    @Override
    public void removeBehaviors(final Predicate<BehaviorInfo> filter) {
        this.change(handle -> this.owner.run(() -> removeBehaviors(handle, filter)));
    }

    @Override
    public Set<NamespacedKey> sensors() {
        final Set<NamespacedKey> sensors = new LinkedHashSet<>();
        brain(this.owned()).blast$sensors().keySet().forEach(sensor -> sensors.add(key(BuiltInRegistries.SENSOR_TYPE, sensor)));
        return sensors;
    }

    @Override
    @SuppressWarnings("unchecked")
    public void addSensor(final NamespacedKey sensor) {
        final SensorType<?> type = find(BuiltInRegistries.SENSOR_TYPE, sensor);
        this.change(handle -> brain(handle).blast$addSensor((SensorType<? extends Sensor<? super LivingEntity>>) type));
    }

    @Override
    public void removeSensor(final NamespacedKey sensor) {
        final SensorType<?> type = find(BuiltInRegistries.SENSOR_TYPE, sensor);
        this.change(handle -> brain(handle).blast$sensors().remove(type));
    }

    @Override
    public Set<NamespacedKey> memories() {
        final Set<NamespacedKey> memories = new LinkedHashSet<>();
        brain(this.owned()).forEach(new Brain.Visitor() {
            @Override
            public <U> void acceptEmpty(final MemoryModuleType<U> type) {
            }

            @Override
            public <U> void accept(final MemoryModuleType<U> type, final U value, final long timeToLive) {
                this.accept(type, value);
            }

            @Override
            public <U> void accept(final MemoryModuleType<U> type, final U value) {
                memories.add(key(BuiltInRegistries.MEMORY_MODULE_TYPE, type));
            }
        });
        return memories;
    }

    @Override
    public Optional<Object> memory(final NamespacedKey memory) {
        final MemoryModuleType<?> type = find(BuiltInRegistries.MEMORY_MODULE_TYPE, memory);
        final Mob handle = this.owned();
        final Optional<?> value = brain(handle).getMemoryInternal(type);
        return value == null ? Optional.empty() : value.map(found -> toBukkit((ServerLevel) handle.level(), found));
    }

    @Override
    @SuppressWarnings("unchecked")
    public void setMemory(final NamespacedKey memory, final @Nullable Object value, final @Nullable Duration expiry) {
        final MemoryModuleType<Object> type = (MemoryModuleType<Object>) find(BuiltInRegistries.MEMORY_MODULE_TYPE, memory);
        final Object converted = value == null ? null : fromBukkit(memory, MemoryTypes.TYPES.get(type), value);
        this.change(handle -> {
            final Brain<LivingEntity> brain = brain(handle);
            if (converted == null) {
                brain.eraseMemory(type);
                return;
            }
            brain.blast$registerMemory(type); // it would be ignored otherwise
            if (expiry == null) {
                brain.setMemory(type, converted);
            } else {
                brain.setMemoryWithExpiry(type, converted, Math.max(1L, expiry.toMillis() / 50L));
            }
        });
    }

    /** The types of the memories of the game. Those of mods are unknown. */
    private static final class MemoryTypes {
        static final Map<MemoryModuleType<?>, Type> TYPES = new HashMap<>();

        static {
            for (final Field field : MemoryModuleType.class.getFields()) {
                if (Modifier.isStatic(field.getModifiers()) && field.getGenericType() instanceof final ParameterizedType type) {
                    try {
                        if (field.get(null) instanceof final MemoryModuleType<?> memory) {
                            TYPES.put(memory, type.getActualTypeArguments()[0]);
                        }
                    } catch (final IllegalAccessException ex) {
                        throw new ExceptionInInitializerError(ex);
                    }
                }
            }
        }
    }

    private static Object toBukkit(final ServerLevel level, final Object value) {
        return switch (value) {
            case final Entity entity -> entity.getBukkitEntity();
            case final BlockPos pos -> CraftLocation.toBukkit(pos, level);
            case final GlobalPos pos -> {
                final ServerLevel other = MinecraftServer.getServer().getLevel(pos.dimension());
                yield other == null ? pos.toString() : CraftLocation.toBukkit(pos.pos(), other);
            }
            case final Vec3 pos -> CraftLocation.toBukkit(pos, level);
            case final WalkTarget target -> CraftLocation.toBukkit(target.getTarget().currentPosition(), level);
            case final PositionTracker target -> CraftLocation.toBukkit(target.currentPosition(), level);
            case final net.minecraft.world.item.ItemStack item -> CraftItemStack.asBukkitCopy(item);
            case final net.minecraft.world.damagesource.DamageSource source -> new CraftDamageSource(source);
            case final Unit unit -> true;
            case final Collection<?> values -> values.stream().map(element -> toBukkit(level, element)).toList();
            case final Boolean bool -> bool;
            case final Number number -> number;
            case final java.util.UUID uuid -> uuid;
            default -> value.toString();
        };
    }

    private static Object fromBukkit(final NamespacedKey memory, final @Nullable Type type, final Object value) {
        if (type instanceof final ParameterizedType collection && collection.getRawType() instanceof final Class<?> raw
            && value instanceof final Collection<?> values) {
            final Type element = collection.getActualTypeArguments()[0];
            if (raw == List.class || raw == Set.class) {
                final Collection<Object> result = raw == List.class ? new ArrayList<>() : new HashSet<>();
                values.forEach(entry -> result.add(fromBukkit(memory, element, entry)));
                return result;
            }
        }
        if (type instanceof final Class<?> target) {
            Object converted = switch (value) {
                case final org.bukkit.entity.Entity entity -> {
                    final Entity handle = ((CraftEntity) entity).getHandleRaw();
                    yield target == WalkTarget.class ? new WalkTarget(handle, 1.0F, 1) : target == PositionTracker.class ? new EntityTracker(handle, true) : handle;
                }
                case final Location location -> {
                    final BlockPos pos = CraftLocation.toBlockPos(location);
                    if (target == GlobalPos.class) {
                        yield GlobalPos.of(((CraftWorld) Objects.requireNonNull(location.getWorld(), "The location has no world")).getHandle().dimension(), pos);
                    }
                    yield target == WalkTarget.class ? new WalkTarget(pos, 1.0F, 1)
                        : target == PositionTracker.class ? new BlockPosTracker(pos)
                        : target == Vec3.class ? new Vec3(location.getX(), location.getY(), location.getZ()) : pos;
                }
                case final org.bukkit.inventory.ItemStack item -> CraftItemStack.asNMSCopy(item);
                case final org.bukkit.craftbukkit.damage.CraftDamageSource source -> source.getHandle();
                case final Boolean bool when target == Unit.class && bool -> Unit.INSTANCE;
                case final Number number when target == Long.class -> number.longValue();
                case final Number number when target == Integer.class -> number.intValue();
                default -> value;
            };
            if (target.isInstance(converted)) {
                return converted;
            }
        }
        throw new IllegalArgumentException("The memory " + memory + " cannot be set to a " + value.getClass().getName()
            + (type == null ? ", because its type is unknown" : ", because it needs a " + type.getTypeName()));
    }

    /** Runs a {@link MobBehavior}. */
    private static final class CustomBehavior implements BehaviorControl<LivingEntity> {

        private final Owner owner;
        private final MobBehavior behavior;
        private Behavior.Status status = Behavior.Status.STOPPED;

        private CustomBehavior(final Owner owner, final MobBehavior behavior) {
            this.owner = owner;
            this.behavior = behavior;
        }

        private static org.bukkit.entity.Mob mob(final LivingEntity body) {
            return (org.bukkit.entity.Mob) body.getBukkitEntity();
        }

        @Override
        public Behavior.Status getStatus() {
            return this.status;
        }

        @Override
        public Set<MemoryModuleType<?>> getRequiredMemories() {
            return Set.of();
        }

        @Override
        public boolean tryStart(final ServerLevel level, final LivingEntity body, final long timestamp) {
            return this.owner.call(() -> {
                if (!this.behavior.canStart(mob(body))) {
                    return false;
                }
                this.status = Behavior.Status.RUNNING;
                this.behavior.start(mob(body));
                return true;
            });
        }

        @Override
        public void tickOrStop(final ServerLevel level, final LivingEntity body, final long timestamp) {
            this.owner.run(() -> {
                if (this.behavior.canContinue(mob(body))) {
                    this.behavior.tick(mob(body));
                } else {
                    this.doStop(level, body, timestamp);
                }
            });
        }

        @Override
        public void doStop(final ServerLevel level, final LivingEntity body, final long timestamp) {
            this.status = Behavior.Status.STOPPED;
            this.owner.run(() -> this.behavior.stop(mob(body)));
        }

        @Override
        public String debugString() {
            return this.behavior.name();
        }
    }

    // ---------------------------------------------------------------- paths

    private static PathType type(final PathKind kind) {
        return PathType.valueOf(kind.name());
    }

    @Override
    public float pathCost(final PathKind kind) {
        return this.owned().getPathfindingMalus(type(kind));
    }

    @Override
    public void setPathCost(final PathKind kind, final @Nullable Float cost) {
        final PathType type = type(kind);
        this.change(handle -> {
            if (cost == null) {
                handle.blast$resetPathfindingMalus(type);
            } else {
                handle.setPathfindingMalus(type, cost);
            }
        });
    }

    @Override
    public Registration modifyPaths(final UnaryOperator<List<Location>> operator) {
        final PathOperator added = new PathOperator(this.owner, Objects.requireNonNull(operator, "operator"));
        this.owner.checkEnabled();
        final Mob handle = (Mob) this.mob.getHandleRaw();
        final State state = state(handle);
        state.paths.add(added);
        this.owner.mobs.add(handle);
        // the mob is not kept in memory only because of this
        final java.lang.ref.WeakReference<State> reference = new java.lang.ref.WeakReference<>(state);
        return () -> {
            final State found = reference.get();
            if (found != null) {
                found.paths.removeIf(other -> other == added);
            }
        };
    }

    /** @return the path to use instead, or null to stay */
    public static @Nullable Path modify(final Mob mob, final Path path) {
        final State state = mob.blast$ai;
        if (state == null || state.paths.isEmpty() || path.blast$modified) {
            return path;
        }
        final ServerLevel level = (ServerLevel) mob.level();
        final Map<BlockPos, Node> nodes = new HashMap<>();
        List<Location> locations = new ArrayList<>();
        for (int i = path.getNextNodeIndex(); i < path.getNodeCount(); i++) {
            final Node node = path.getNode(i);
            nodes.put(node.asBlockPos(), node);
            locations.add(CraftLocation.toBukkit(node.asBlockPos(), level));
        }
        for (final PathOperator operator : state.paths) {
            final List<Location> input = List.copyOf(locations);
            try {
                locations = Objects.requireNonNull(operator.owner.call(() -> operator.operator.apply(input)), "The operator returned null");
            } catch (final Throwable thr) {
                Owner.LOGGER.error("{} could not change the path of {}", operator.owner, mob, thr);
            }
        }
        if (locations.isEmpty()) {
            return null;
        }
        final List<Node> changed = new ArrayList<>(locations.size());
        for (final Location location : locations) {
            final BlockPos pos = CraftLocation.toBlockPos(location);
            Node node = nodes.get(pos);
            if (node == null) {
                node = new Node(pos.getX(), pos.getY(), pos.getZ());
                node.type = PathType.WALKABLE;
            }
            changed.add(node);
        }
        final Path result = new Path(changed, changed.getLast().asBlockPos(), true);
        result.blast$modified = true;
        return result;
    }
}
