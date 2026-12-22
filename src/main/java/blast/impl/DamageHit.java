package blast.impl;

import blast.api.DamageContext;
import blast.api.DamageStage;
import blast.api.Registration;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import org.bukkit.craftbukkit.damage.CraftDamageSource;
import org.jspecify.annotations.Nullable;

/** Calls the handlers of {@link blast.api.DamagePipeline} for one hit. Belongs to its {@link DamageContainer}. */
public final class DamageHit {

    private record Handler(Owner owner, Consumer<DamageContext> consumer) {}

    private static final DamageStage[] STAGES = DamageStage.values();
    @SuppressWarnings("unchecked")
    private static final CopyOnWriteArrayList<Handler>[] HANDLERS = new CopyOnWriteArrayList[STAGES.length];
    private static final AtomicInteger COUNT = new AtomicInteger();

    static {
        java.util.Arrays.setAll(HANDLERS, stage -> new CopyOnWriteArrayList<>());
    }

    private final LivingEntity entity;
    private final DamageContainer container;
    private final double[] reductions = new double[STAGES.length];
    /** The stages that were applied, as bits. */
    private int applied;
    private boolean started;
    private boolean ignoresInvulnerability;
    private int invulnerabilityTicks = -1;

    private DamageHit(final LivingEntity entity, final DamageContainer container) {
        this.entity = entity;
        this.container = container;
    }

    static Registration register(final Owner owner, final DamageStage stage, final Consumer<DamageContext> consumer) {
        final Handler handler = new Handler(owner, Objects.requireNonNull(consumer, "handler"));
        final CopyOnWriteArrayList<Handler> handlers = HANDLERS[stage.ordinal()];
        handlers.add(handler);
        COUNT.incrementAndGet();
        return owner.register(() -> {
            // equal handlers are different registrations
            handlers.removeIf(other -> other == handler);
            COUNT.decrementAndGet();
        });
    }

    // ---------------------------------------------------------------- called by LivingEntity, Player and DamageContainer

    /** Applies the first stage. */
    public static void begin(final LivingEntity entity, final DamageContainer container) {
        if (COUNT.get() == 0) {
            return;
        }
        final DamageHit hit = new DamageHit(entity, container);
        container.blast$hit = hit;
        final double damage = container.getNewDamage();
        container.setNewDamage((float) (damage - hit.call(DamageStage.BASE, damage, 0.0)));
    }

    /** From now on, reductions are applied and not only calculated for {@code EntityDamageEvent}. */
    public static void start(final DamageContainer container) {
        if (container.blast$hit != null) {
            container.blast$hit.started = true;
        }
    }

    public static boolean ignoresInvulnerability(final DamageContainer container) {
        return container.blast$hit != null && container.blast$hit.ignoresInvulnerability;
    }

    /** The server replaces the ticks when the entity is hurt again while it is protected. */
    public static void restoreInvulnerabilityTicks(final DamageContainer container) {
        if (container.blast$hit != null && container.blast$hit.invulnerabilityTicks >= 0) {
            container.setPostAttackInvulnerabilityTicks(container.blast$hit.invulnerabilityTicks);
        }
    }

    /** @return the changed amount */
    public float reduce(final DamageContainer.Reduction type, final float amount) {
        final DamageStage stage = switch (type) {
            case INVULNERABILITY -> DamageStage.INVULNERABILITY;
            case ARMOR -> DamageStage.ARMOR;
            case MOB_EFFECTS -> DamageStage.EFFECTS;
            case ENCHANTMENTS -> DamageStage.ENCHANTMENTS;
            case ABSORPTION -> DamageStage.ABSORPTION;
            case INNATE_RESISTANCE -> null;
        };
        if (!this.started || stage == null) {
            return amount;
        }
        this.applied |= 1 << stage.ordinal();
        return (float) this.call(stage, this.container.getNewDamage(), amount);
    }

    /** Applies the effects even if the entity has none, and returns the damage for the next stage. */
    public static float effects(final DamageContainer container, final float damage) {
        final DamageHit hit = container.blast$hit;
        if (hit == null || !hit.started) {
            return damage;
        }
        hit.ensure(DamageContainer.Reduction.MOB_EFFECTS, DamageStage.EFFECTS);
        return container.getNewDamage();
    }

    /** Applies the stages that were skipped because they do not reduce the damage. */
    public static void skipped(final DamageContainer container) {
        final DamageHit hit = container.blast$hit;
        if (hit != null && hit.started) {
            hit.ensure(DamageContainer.Reduction.MOB_EFFECTS, DamageStage.EFFECTS);
            hit.ensure(DamageContainer.Reduction.ENCHANTMENTS, DamageStage.ENCHANTMENTS);
        }
    }

    private void ensure(final DamageContainer.Reduction type, final DamageStage stage) {
        if ((this.applied & 1 << stage.ordinal()) == 0) {
            this.container.setReduction(type, 0.0F);
        }
    }

    /** Applies the last stage and returns the damage for the health. */
    public static float end(final DamageContainer container) {
        final DamageHit hit = container.blast$hit;
        if (hit != null) {
            final double damage = container.getNewDamage();
            container.setNewDamage((float) (damage - hit.call(DamageStage.FINAL, damage, 0.0)));
        }
        return container.getNewDamage();
    }

    private double call(final DamageStage stage, final double incoming, final double reduction) {
        final CopyOnWriteArrayList<Handler> handlers = HANDLERS[stage.ordinal()];
        double current = reduction;
        for (final Handler handler : handlers) {
            final Context context = new Context(stage, incoming, current);
            try {
                handler.owner.run(() -> handler.consumer.accept(context));
            } catch (final Throwable thr) {
                Owner.LOGGER.error("Could not pass the {} stage of the damage to {}", stage, handler.owner, thr);
            } finally {
                context.active = false;
            }
            current = context.reduction;
        }
        this.reductions[stage.ordinal()] = current;
        return current;
    }

    private final class Context implements DamageContext {

        private final DamageStage stage;
        private final double incoming;
        private double reduction;
        private boolean active = true;

        private Context(final DamageStage stage, final double incoming, final double reduction) {
            this.stage = stage;
            this.incoming = incoming;
            this.reduction = reduction;
        }

        private void checkActive() {
            if (!this.active) {
                throw new IllegalStateException("A damage context can only be changed while its handler runs");
            }
        }

        @Override
        public org.bukkit.entity.LivingEntity entity() {
            return (org.bukkit.entity.LivingEntity) DamageHit.this.entity.getBukkitEntity();
        }

        @Override
        public org.bukkit.damage.DamageSource source() {
            return new CraftDamageSource(DamageHit.this.container.getSource());
        }

        @Override
        public DamageStage stage() {
            return this.stage;
        }

        @Override
        public double original() {
            return DamageHit.this.container.getOriginalDamage();
        }

        @Override
        public double incoming() {
            return this.incoming;
        }

        @Override
        public double reduction() {
            return this.stage == DamageStage.BASE || this.stage == DamageStage.FINAL ? 0.0 : this.reduction;
        }

        @Override
        public void setReduction(final double reduction) {
            this.checkActive();
            if (!Double.isFinite(reduction)) {
                throw new IllegalArgumentException("Not a finite number: " + reduction);
            }
            // more than the damage would heal the entity
            this.reduction = Math.min(reduction, this.incoming);
        }

        @Override
        public double damage() {
            return Math.max(0.0, this.incoming - this.reduction);
        }

        @Override
        public void setDamage(final double damage) {
            if (!(damage >= 0.0)) {
                throw new IllegalArgumentException("Damage must not be negative: " + damage);
            }
            this.setReduction(this.incoming - damage);
        }

        @Override
        public double reduction(final DamageStage stage) {
            return stage == DamageStage.BASE || stage == DamageStage.FINAL ? 0.0 : DamageHit.this.reductions[stage.ordinal()];
        }

        @Override
        public void ignoreInvulnerability() {
            this.checkActive();
            if (this.stage != DamageStage.BASE) {
                throw new IllegalStateException("The invulnerability can only be ignored in the BASE stage");
            }
            DamageHit.this.ignoresInvulnerability = true;
        }

        @Override
        public void setInvulnerabilityTicks(final int ticks) {
            this.checkActive();
            DamageHit.this.container.setPostAttackInvulnerabilityTicks(ticks);
            DamageHit.this.invulnerabilityTicks = ticks;
        }
    }
}
