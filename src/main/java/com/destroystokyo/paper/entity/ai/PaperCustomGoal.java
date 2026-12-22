package com.destroystokyo.paper.entity.ai;

import org.bukkit.entity.Mob;

/**
 * Wraps api in vanilla
 */
public class PaperCustomGoal<T extends Mob> extends net.minecraft.world.entity.ai.goal.Goal {

    private final Goal<T> handle;

    public PaperCustomGoal(Goal<T> handle) {
        this.handle = handle;

        this.setFlags(MobGoalHelper.paperToVanilla(handle.getTypes()));
    }

    @Override
    public boolean canUse() {
        return this.call(handle::shouldActivate); // Blast - compatibility gate
    }

    @Override
    public boolean canContinueToUse() {
        return this.call(handle::shouldStayActive); // Blast - compatibility gate
    }

    @Override
    public void start() {
        this.call(() -> { handle.start(); return true; }); // Blast - compatibility gate
    }

    @Override
    public void stop() {
        this.call(() -> { handle.stop(); return true; }); // Blast - compatibility gate
    }

    @Override
    public void tick() {
        this.call(() -> { handle.tick(); return true; }); // Blast - compatibility gate
    }

    // Blast start - compatibility gate, event causes
    private boolean call(final java.util.function.BooleanSupplier method) {
        final blast.impl.CauseNode cause = blast.impl.Causes.enter(blast.gate.GateOwners.of(this.handle.getClass()));
        final boolean gate = blast.gate.CompatGate.begin(this.handle.getClass());
        try {
            return method.getAsBoolean();
        } finally {
            blast.gate.CompatGate.end(gate);
            blast.impl.Causes.restore(cause);
        }
    }
    // Blast end - compatibility gate, event causes

    public Goal<T> getHandle() {
        return handle;
    }

    public GoalKey<T> getKey() {
        return handle.getKey();
    }
}
