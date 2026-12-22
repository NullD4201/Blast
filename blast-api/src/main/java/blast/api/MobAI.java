package blast.api;

import com.destroystokyo.paper.entity.ai.Goal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Mob;
import org.jspecify.annotations.Nullable;

/**
 * The behaviour of a mob. Most mobs use goals. Villagers, piglins, wardens and other newer mobs use a brain with
 * activities, sensors and memories.
 *
 * <p>Methods that return a value have to be called in the region of the mob. Changes are not saved, and are lost when the
 * mob is unloaded. A villager also rebuilds its brain when its profession changes or when it grows up.</p>
 */
public interface MobAI {

    // ---------------------------------------------------------------- goals

    /** A goal that chooses what to do, or whom to attack if {@code target} is set. Lower priorities come first. */
    record GoalInfo(String name, int priority, boolean target, boolean running, Object handle) {}

    List<GoalInfo> goals();

    /** Adds a goal. It is a target goal if its only type is {@code TARGET}. It is removed with the plugin. */
    <T extends Mob> void addGoal(int priority, Goal<T> goal);

    void removeGoals(Predicate<GoalInfo> filter);

    /** Replaces matching goals by one with the priority of the first of them. Does nothing if none matches. */
    <T extends Mob> void replaceGoal(Predicate<GoalInfo> filter, Goal<T> goal);

    // ---------------------------------------------------------------- brain

    /** Whether the mob has a brain with activities. */
    boolean hasBrain();

    Set<NamespacedKey> activeActivities();

    /** Switches to an activity such as {@code minecraft:panic}. Does nothing if its requirements are not met. */
    void activate(NamespacedKey activity);

    /** Something that a mob does during an activity. */
    record BehaviorInfo(String name, NamespacedKey activity, int priority, boolean running, Object handle) {}

    List<BehaviorInfo> behaviors();

    /** Adds a behaviour to an activity. It is removed with the plugin. */
    void addBehavior(NamespacedKey activity, int priority, MobBehavior behavior);

    void removeBehaviors(Predicate<BehaviorInfo> filter);

    Set<NamespacedKey> sensors();

    void addSensor(NamespacedKey sensor);

    void removeSensor(NamespacedKey sensor);

    /** The names of all memories that currently have a value. */
    Set<NamespacedKey> memories();

    /**
     * The value of a memory. Entities, locations, items and damage sources are returned as their Bukkit types, and
     * values without a Bukkit type are returned as text.
     */
    Optional<Object> memory(NamespacedKey memory);

    /**
     * Changes a memory. Uses the same types as {@link #memory(NamespacedKey)}. Memories with a type that cannot be created from
     * a Bukkit type cannot be changed.
     *
     * @param value  the value, or null to forget it
     * @param expiry when it is forgotten, or null to keep it
     * @throws IllegalArgumentException if the memory does not exist or needs another type
     */
    void setMemory(NamespacedKey memory, @Nullable Object value, @Nullable Duration expiry);

    // ---------------------------------------------------------------- paths

    /** The cost of walking through something. Mobs prefer cheaper paths, and never use ones with a negative cost. */
    float pathCost(PathKind kind);

    /** Changes the cost of walking through something, or resets it to the default of the game if it is null. */
    void setPathCost(PathKind kind, @Nullable Float cost);

    /**
     * Changes every new path of the mob. The operator receives the blocks from the first to the last one, and returns the ones to
     * use. An empty list cancels the path. It runs in the region of the mob.
     */
    Registration modifyPaths(UnaryOperator<List<Location>> operator);
}
