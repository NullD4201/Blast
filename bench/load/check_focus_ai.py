"""Check compiled goal selection against the original per-flag rule after youerJar."""
from pathlib import Path
import os
import subprocess
import tempfile


code = """
import java.util.*;
import net.minecraft.world.entity.ai.goal.*;

class FocusAI {
    static class Task extends Goal {
        final boolean interruptible;
        Task(int bits, boolean interruptible) {
            this.interruptible = interruptible;
            for (Flag f : Flag.values()) if ((bits & (1 << f.ordinal())) != 0) addFlag(f);
        }
        public boolean canUse() { return true; }
        public boolean isInterruptable() { return interruptible; }
    }
    static class Custom extends WrappedGoal {
        int reads;
        Custom() { super(0, new Task(15, true)); }
        public int getPriority() { return ++reads == 3 ? Integer.MAX_VALUE : 0; }
    }
    static class Locks extends EnumMap<Goal.Flag, WrappedGoal> {
        int lookups;
        Locks() { super(Goal.Flag.class); }
        public WrappedGoal getOrDefault(Object key, WrappedGoal fallback) {
            lookups++;
            return super.getOrDefault(key, fallback);
        }
    }
    public static void main(String[] args) throws Exception {
        var method = GoalSelector.class.getDeclaredMethod("goalCanBeReplacedForAllFlags", WrappedGoal.class, Map.class);
        method.setAccessible(true);
        boolean enabled = Boolean.getBoolean("blast.region.focusTicks");
        int cases = 0;
        var locks = new Locks();
        for (int occupied=0; occupied<16; occupied++) {
            locks.clear();
            for (var f : Goal.Flag.values()) if ((occupied & (1<<f.ordinal())) != 0)
                locks.put(f, new WrappedGoal(f.ordinal(), new Task(0, f.ordinal()!=1)));
            for (int bits=0; bits<16; bits++) for (int p:new int[]{-1,0,1,2,3,Integer.MAX_VALUE}) {
                var goal = new WrappedGoal(p, new Task(bits, true));
                boolean expected = true;
                for (var f : Goal.Flag.values()) if ((bits & (1 << f.ordinal())) != 0) {
                    var owner = locks.get(f);
                    if (owner == null ? p == Integer.MAX_VALUE : !owner.canBeReplacedBy(goal)) expected = false;
                }
                locks.lookups = 0;
                if ((boolean)method.invoke(null, goal, locks) != expected) throw new AssertionError("replacement");
                if (occupied==0 && bits!=0 && (locks.lookups==0)!=enabled) throw new AssertionError("mode");
                cases++;
            }
        }
        locks.clear();
        var custom = new Custom();
        if ((boolean)method.invoke(null, custom, locks) || custom.reads != 3) throw new AssertionError("custom priority");
        System.out.println("focusTicks=" + enabled + " replacement cases=" + cases + " custom=1");
    }
}
"""
with tempfile.TemporaryDirectory() as tmp:
    source = Path(tmp) / "FocusAI.java"
    source.write_text(code, encoding="utf8")
    args = Path(tmp) / "classes.args"
    cp = Path("run/gate.args").read_text(encoding="utf8").strip()
    args.write_text(cp.replace('-cp "', f'-cp "{Path(tmp).as_posix()}{os.pathsep}', 1), encoding="utf8")
    subprocess.run(["javac", "-proc:none", "@run/gate.args", "-d", tmp, str(source),
                    "bench/load/GoalCleanupTest.java"], check=True)
    for enabled in ("false", "true"):
        for test in ("FocusAI", "GoalCleanupTest"):
            subprocess.run(["java", "-Dblast.region.focusTicks=" + enabled, "@" + str(args), test], check=True)
