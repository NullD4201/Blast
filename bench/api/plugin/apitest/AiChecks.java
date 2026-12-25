package apitest;

import blast.api.BlastApi;
import blast.api.MobAI;
import blast.api.MobBehavior;
import blast.api.PathKind;
import blast.api.Registration;
import com.destroystokyo.paper.entity.ai.Goal;
import com.destroystokyo.paper.entity.ai.GoalKey;
import com.destroystokyo.paper.entity.ai.GoalType;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Villager;
import org.bukkit.entity.Zombie;
import org.bukkit.plugin.java.JavaPlugin;

final class AiChecks extends Checks {

    AiChecks(final JavaPlugin plugin) {
        super(plugin);
    }

    private static final class Counting implements Goal<Mob> {
        final AtomicInteger ticks = new AtomicInteger(), stops = new AtomicInteger();
        final GoalKey<Mob> key;
        final EnumSet<GoalType> types;
        volatile Runnable onTick = () -> { };

        Counting(final JavaPlugin plugin, final String name, final GoalType type) {
            this.key = GoalKey.of(Mob.class, new NamespacedKey(plugin, name));
            this.types = EnumSet.of(type);
        }

        @Override
        public boolean shouldActivate() {
            return true;
        }

        @Override
        public void tick() {
            this.ticks.incrementAndGet();
            this.onTick.run();
        }

        @Override
        public void stop() {
            this.stops.incrementAndGet();
        }

        @Override
        public GoalKey<Mob> getKey() {
            return this.key;
        }

        @Override
        public EnumSet<GoalType> getTypes() {
            return this.types;
        }
    }

    private static NamespacedKey key(final String name) {
        return NamespacedKey.minecraft(name);
    }

    @Override
    void run() throws Exception {
        final BlastApi api = BlastApi.of(this.plugin);
        final Location at = bot(0).getLocation().add(0, 0, 4);
        final Zombie zombie = this.at(at, () -> at.getWorld().spawn(at, Zombie.class, mob -> {
            mob.setShouldBurnInDay(false);
            mob.leaveVehicle(); // 드물게 닭을 타고 나오면 순간이동할 수 없다
            mob.setAdult();
            mob.getEquipment().clear(); // 드물게 창을 가지고 나와 다른 시험의 엔티티를 공격한다
        }));
        final Villager villager = this.at(at, () -> at.getWorld().spawn(at, Villager.class));
        final MobAI ai = api.ai(zombie);

        this.test("ai: add and remove goals", () -> {
            final Counting goal = new Counting(this.plugin, "count", GoalType.MOVE);
            this.on(zombie, () -> {
                check(ai.goals().stream().anyMatch(MobAI.GoalInfo::target) && ai.goals().stream().anyMatch(info -> !info.target()), "goals " + ai.goals());
                return null;
            });
            ai.removeGoals(info -> !info.target()); // 다른 스레드에서 호출
            ai.addGoal(1, goal);
            this.untilTrue(() -> goal.ticks.get() > 5);
            this.on(zombie, () -> {
                final List<MobAI.GoalInfo> left = ai.goals().stream().filter(info -> !info.target()).toList();
                same(1, left.size());
                check(left.getFirst().handle() == goal && left.getFirst().running() && left.getFirst().priority() == 1, left);
                return null;
            });
            ai.removeGoals(info -> info.handle() == goal);
            this.until(1, goal.stops::get);
        });
        this.test("ai: change goals while they run", () -> {
            final Counting first = new Counting(this.plugin, "first", GoalType.LOOK), next = new Counting(this.plugin, "next", GoalType.LOOK);
            first.onTick = () -> ai.replaceGoal(info -> info.handle() == first, next);
            ai.addGoal(3, first);
            this.untilTrue(() -> next.ticks.get() > 3);
            this.on(zombie, () -> {
                final List<MobAI.GoalInfo> own = ai.goals().stream().filter(info -> info.handle() instanceof Counting).toList();
                check(own.size() == 1 && own.getFirst().handle() == next && own.getFirst().priority() == 3, own);
                return null;
            });
            ai.removeGoals(info -> info.handle() == next);
        });
        this.test("ai: read outside of the region", () -> {
            try {
                ai.goals();
                check(false, "no exception");
            } catch (final UnsupportedOperationException | IllegalStateException expected) {
                // 담당 region 이 아니면 읽을 수 없다
            }
        });
        this.test("ai: path cost and changed paths", () -> {
            final Location start = at.clone(), target = at.clone().add(8, 0, 0), detour = at.clone().add(4, 0, 4);
            this.teleport(zombie, start);
            this.untilTrue(() -> this.on(zombie, () -> zombie.isOnGround())); // 공중에서는 길을 찾지 않는다
            final List<Integer> lengths = new ArrayList<>();
            final Registration change = ai.modifyPaths(path -> {
                lengths.add(path.size());
                final List<Location> result = new ArrayList<>();
                for (int i = 1; i <= 4; i++) result.add(start.clone().add(i, 0, i));
                for (int i = 1; i <= 4; i++) result.add(start.clone().add(4 + i, 0, 4 - i));
                return result;
            });
            this.on(zombie, () -> {
                near(8, ai.pathCost(PathKind.WATER));
                ai.setPathCost(PathKind.WATER, -1F);
                near(-1, ai.pathCost(PathKind.WATER));
                ai.setPathCost(PathKind.WATER, null);
                near(8, ai.pathCost(PathKind.WATER));
                check(zombie.getPathfinder().moveTo(target, 1.2), "no path");
                check(zombie.getPathfinder().getCurrentPath() != null, "no current path");
                same(8, zombie.getPathfinder().getCurrentPath().getPoints().size());
                return null;
            });
            check(!lengths.isEmpty() && lengths.getFirst() > 3, lengths);
            final double[] closest = {100};
            try {
                this.untilTrue(() -> this.on(zombie, () -> {
                    closest[0] = Math.min(closest[0], zombie.getLocation().distance(detour));
                    return zombie.getLocation().distance(target) < 1.8;
                }));
            } catch (final AssertionError error) {
                throw new AssertionError(this.on(zombie, () -> "stopped at " + zombie.getLocation().subtract(start).toVector() + ", path " + (zombie.getPathfinder().getCurrentPath() != null)
                    + ", nearby " + zombie.getNearbyEntities(3, 3, 3)), error);
            }
            check(closest[0] < 1.5, "the detour was not used, distance " + closest[0]);
            change.cancel();
            this.on(zombie, () -> {
                final int before = lengths.size();
                zombie.getPathfinder().moveTo(start, 1);
                same(before, lengths.size());
                return null;
            });
        });

        final MobAI brain = api.ai(villager);
        this.test("ai: brain", () -> {
            final AtomicInteger starts = new AtomicInteger(), ticks = new AtomicInteger(), stops = new AtomicInteger();
            final boolean[] active = {true};
            this.on(villager, () -> {
                check(brain.hasBrain() && !ai.hasBrain(), "brain");
                check(brain.activeActivities().contains(key("core")), brain.activeActivities());
                check(!brain.behaviors().isEmpty() && brain.sensors().contains(key("nearest_players")), brain.sensors());
                return null;
            });
            brain.addBehavior(key("core"), 0, new MobBehavior() {
                @Override
                public boolean canStart(final Mob mob) {
                    return active[0];
                }

                @Override
                public void start(final Mob mob) {
                    starts.incrementAndGet();
                }

                @Override
                public void tick(final Mob mob) {
                    ticks.incrementAndGet();
                }

                @Override
                public void stop(final Mob mob) {
                    stops.incrementAndGet();
                }

                @Override
                public String name() {
                    return "test behaviour";
                }
            });
            this.untilTrue(() -> ticks.get() > 5);
            active[0] = false;
            this.until(1, stops::get);
            same(1, starts.get());
            active[0] = true;
            this.untilTrue(() -> starts.get() == 2);
            brain.removeBehaviors(info -> info.name().equals("test behaviour"));
            this.until(2, stops::get);
            brain.removeSensor(key("nearest_players"));
            this.untilTrue(() -> this.on(villager, () -> !brain.sensors().contains(key("nearest_players"))));
            brain.addSensor(key("nearest_players"));
            this.untilTrue(() -> this.on(villager, () -> brain.sensors().contains(key("nearest_players"))));
            brain.removeBehaviors(info -> true);
            this.on(villager, () -> {
                brain.activate(key("panic"));
                return null;
            });
        });
        this.test("ai: memories", () -> {
            this.on(villager, () -> {
                final Location home = at.toBlockLocation();
                brain.setMemory(key("home"), home, null);
                same(home, brain.memory(key("home")).orElseThrow());
                check(brain.memories().contains(key("home")), brain.memories());
                brain.setMemory(key("home"), null, null);
                same(false, brain.memory(key("home")).isPresent());
                brain.setMemory(key("attack_target"), zombie, Duration.ofMillis(500)); // 주민은 원래 사용하지 않는 기억
                same(zombie, brain.memory(key("attack_target")).orElseThrow());
                brain.setMemory(key("last_slept"), 5, null);
                same(5L, brain.memory(key("last_slept")).orElseThrow());
                try {
                    brain.setMemory(key("home"), "text", null);
                    check(false, "wrong type was accepted");
                } catch (final IllegalArgumentException expected) {
                    // 형식이 다르면 거부한다
                }
                return null;
            });
            this.untilTrue(() -> this.on(villager, () -> brain.memory(key("attack_target")).isEmpty()));
        });
        for (final Mob mob : List.of(zombie, villager)) {
            this.on(mob, () -> {
                mob.remove();
                return null;
            });
        }
    }
}
