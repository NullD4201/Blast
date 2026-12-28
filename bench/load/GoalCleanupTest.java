import java.util.EnumSet;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.GoalSelector;

/** A stopped higher-priority goal must release every flag in the same tick. */
public final class GoalCleanupTest {
    private static final class Task extends Goal {
        boolean active = true;
        int starts, stops, ticks;
        Task(EnumSet<Flag> flags) { setFlags(flags); }
        public boolean canUse() { return active; }
        public void start() { starts++; }
        public void stop() { stops++; }
        public void tick() { ticks++; }
    }

    public static void main(String[] args) {
        int checked = 0;
        for (int bits = 1; bits < 1 << Goal.Flag.values().length; bits++) {
            var flags = EnumSet.noneOf(Goal.Flag.class);
            for (var flag : Goal.Flag.values()) if ((bits & (1 << flag.ordinal())) != 0) flags.add(flag);
            for (var flag : flags) {
                var selector = new GoalSelector();
                var high = new Task(flags);
                var low = new Task(EnumSet.of(flag));
                selector.addGoal(1, high);
                selector.addGoal(2, low);
                selector.tick();
                selector.tick();
                if (high.ticks != 2 || high.starts != 1 || low.starts != 0) throw new AssertionError("priority");
                high.active = false;
                selector.tick();
                if (high.stops != 1 || low.starts != 1 || low.ticks != 1) throw new AssertionError("release");
                selector.disableControlFlag(flag);
                selector.tick();
                if (low.stops != 1 || low.ticks != 1) throw new AssertionError("disable");
                selector.enableControlFlag(flag);
                selector.tick();
                if (low.starts != 2 || selector.blast$isTicking()) throw new AssertionError("resume");
                checked++;
            }
        }
        System.out.println("Goal transitions passed: " + checked);
    }
}
