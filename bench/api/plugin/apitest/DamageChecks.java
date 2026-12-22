package apitest;

import blast.api.BlastApi;
import blast.api.DamageContext;
import blast.api.DamageStage;
import blast.api.Registration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.damage.DamageType;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

final class DamageChecks extends Checks {

    DamageChecks(final JavaPlugin plugin) {
        super(plugin);
    }

    private static final double DAMAGE = 10.0;

    private final List<Registration> registered = new ArrayList<>();

    private void on(final DamageStage stage, final Consumer<DamageContext> handler) {
        this.registered.add(BlastApi.of(this.plugin).damage().on(stage, handler));
    }

    private void hit(final String name, final LivingEntity target, final Callable<Void> body) {
        this.test("damage: " + name, () -> {
            try {
                this.on(target, () -> {
                    target.setHealth(target.getAttribute(Attribute.MAX_HEALTH).getValue());
                    target.setAbsorptionAmount(0);
                    target.setNoDamageTicks(0);
                    return body.call();
                });
            } finally {
                this.registered.forEach(Registration::cancel);
                this.registered.clear();
            }
        });
    }

    private static int armorDamage(final LivingEntity target) {
        return ((org.bukkit.inventory.meta.Damageable) target.getEquipment().getChestplate().getItemMeta()).getDamage();
    }

    private static double lost(final LivingEntity target) {
        final double before = target.getHealth();
        target.damage(DAMAGE, org.bukkit.damage.DamageSource.builder(DamageType.MOB_ATTACK).build());
        return before - target.getHealth();
    }

    @Override
    void run() throws Exception {
        final Location at = bot(0).getLocation().add(-3, 0, 0);
        final Zombie zombie = this.at(at, () -> at.getWorld().spawn(at, Zombie.class, mob -> {
            mob.setAI(false);
            mob.setAdult();
            mob.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
            mob.getEquipment().clear();
        }));
        this.targets("mob", zombie);
        final Player player = bot(1);
        this.on(player, () -> {
            player.setGameMode(GameMode.SURVIVAL);
            player.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
            return null;
        });
        this.targets("player", player);
        this.on(player, () -> {
            player.getInventory().setArmorContents(null);
            player.clearActivePotionEffects();
            player.setGameMode(GameMode.CREATIVE);
            return null;
        });
        this.on(zombie, () -> {
            zombie.remove();
            return null;
        });
    }

    private void targets(final String kind, final LivingEntity target) {
        final double[] plain = new double[1], armored = new double[1];
        this.hit(kind + " without handlers", target, () -> {
            plain[0] = lost(target); // 좀비는 기본 방어력이 있다
            final ItemStack chest = new ItemStack(Material.DIAMOND_CHESTPLATE);
            chest.addUnsafeEnchantment(Enchantment.PROTECTION, 4);
            target.getEquipment().setChestplate(chest);
            target.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 100000, 1));
            return null;
        });
        this.test("damage: " + kind + " equipment", () -> Thread.sleep(150)); // 장비의 능력치는 다음 틱에 적용된다
        this.hit(kind + " stages in order", target, () -> {
            armored[0] = lost(target);
            check(armored[0] < plain[0] - 1, "armor has no effect: " + armored[0]);
            target.setNoDamageTicks(0);
            final StringBuilder order = new StringBuilder();
            final double[] sum = new double[2];
            for (final DamageStage stage : DamageStage.values()) {
                this.on(stage, hit -> {
                    order.append(stage.name().charAt(0));
                    check(stage == hit.stage() && hit.entity().equals(target), "context");
                    near(hit.incoming() - hit.reduction(), hit.damage());
                    sum[0] += hit.reduction();
                    sum[1] = hit.damage();
                });
            }
            near(armored[0], lost(target));
            same("BAEEAF", order.toString()); // 무적 시간이 아니면 INVULNERABILITY 는 없다
            near(DAMAGE, sum[0] + sum[1]);
            near(armored[0], sum[1]);
            return null;
        });
        this.hit(kind + " change armor and effects", target, () -> {
            this.on(DamageStage.ARMOR, hit -> hit.setReduction(0));
            this.on(DamageStage.EFFECTS, hit -> hit.setReduction(5));
            this.on(DamageStage.ENCHANTMENTS, hit -> {
                near(5, hit.incoming());
                near(5, hit.reduction(DamageStage.EFFECTS));
                check(hit.reduction() > 0.5 && hit.reduction() < 1, "protection was not calculated from the changed damage: " + hit.reduction());
                hit.setReduction(1);
            });
            near(4, lost(target));
            return null;
        });
        this.hit(kind + " base and final", target, () -> {
            this.on(DamageStage.BASE, hit -> hit.setDamage(hit.damage() * 2));
            near(DAMAGE, DAMAGE);
            final double doubled = lost(target);
            check(doubled > armored[0] * 1.5, "base was not changed: " + doubled);
            target.setNoDamageTicks(0);
            this.on(DamageStage.FINAL, hit -> hit.setDamage(0));
            near(0, lost(target));
            target.setNoDamageTicks(0);
            this.on(DamageStage.FINAL, hit -> hit.setDamage(7.5));
            near(7.5, lost(target));
            return null;
        });
        this.hit(kind + " absorption", target, () -> {
            final var attribute = target.getAttribute(Attribute.MAX_ABSORPTION);
            attribute.setBaseValue(20);
            target.setAbsorptionAmount(20);
            this.on(DamageStage.ABSORPTION, hit -> {
                near(hit.incoming(), hit.reduction()); // 전부 흡수
                hit.setReduction(hit.incoming() / 2);
            });
            near(armored[0] / 2, lost(target));
            near(20 - armored[0] / 2, target.getAbsorptionAmount());
            target.setAbsorptionAmount(0);
            attribute.setBaseValue(0);
            return null;
        });
        this.hit(kind + " invulnerability", target, () -> {
            near(armored[0], lost(target));
            near(0, lost(target)); // 같은 피해는 무시된다
            this.on(DamageStage.BASE, hit -> hit.ignoreInvulnerability());
            near(armored[0], lost(target));
            this.on(DamageStage.BASE, hit -> hit.setInvulnerabilityTicks(3));
            near(armored[0], lost(target));
            same(3, target.getNoDamageTicks());
            return null;
        });
        this.hit(kind + " invulnerability stage", target, () -> {
            lost(target);
            final double[] seen = {-1};
            this.on(DamageStage.BASE, hit -> hit.setDamage(DAMAGE * 2));
            this.on(DamageStage.INVULNERABILITY, hit -> {
                seen[0] = hit.reduction();
                hit.setReduction(0);
            });
            final double second = lost(target);
            near(DAMAGE, seen[0]);
            check(second > armored[0] * 1.5, "the reduction was not changed: " + second);
            return null;
        });
        this.hit(kind + " shares values with NeoForge", target, () -> {
            this.on(DamageStage.ARMOR, hit -> hit.setReduction(3));
            this.on(DamageStage.EFFECTS, hit -> hit.setReduction(2));
            this.on(DamageStage.ENCHANTMENTS, hit -> hit.setReduction(1));
            final double[] seen = new double[4];
            final Consumer<LivingDamageEvent.Pre> pre = event -> {
                seen[0] = event.getContainer().getReduction(DamageContainer.Reduction.ARMOR);
                seen[1] = event.getContainer().getReduction(DamageContainer.Reduction.MOB_EFFECTS);
                seen[2] = event.getContainer().getReduction(DamageContainer.Reduction.ENCHANTMENTS);
                seen[3] = event.getNewDamage();
                event.setNewDamage(2.5F);
            };
            NeoForge.EVENT_BUS.addListener(LivingDamageEvent.Pre.class, pre);
            try {
                near(2.5, lost(target));
            } finally {
                NeoForge.EVENT_BUS.unregister(pre);
            }
            near(3, seen[0]);
            near(2, seen[1]);
            near(1, seen[2]);
            near(4, seen[3]);
            return null;
        });
        this.hit(kind + " Bukkit event", target, () -> {
            final Listener listener = new Listener() {
                @EventHandler
                @SuppressWarnings("deprecation")
                public void onDamage(final EntityDamageEvent event) {
                    event.setDamage(EntityDamageEvent.DamageModifier.ARMOR, 0);
                    event.setDamage(EntityDamageEvent.DamageModifier.RESISTANCE, 0);
                    event.setDamage(EntityDamageEvent.DamageModifier.MAGIC, -1);
                }
            };
            org.bukkit.Bukkit.getPluginManager().registerEvents(listener, this.plugin);
            try {
                near(DAMAGE - 1, lost(target));
            } finally {
                HandlerList.unregisterAll(listener);
            }
            return null;
        });
        for (final double damage : new double[] {-1, 14, 4}) {
            this.hit(kind + " Bukkit final damage " + damage, target, () -> {
                final EntityDamageEvent[] seen = new EntityDamageEvent[1];
                final Listener listener = new Listener() {
                    @EventHandler
                    public void onDamage(final EntityDamageEvent event) {
                        if (damage >= 0) event.setDamage(damage); // 아니면 바꾸지 않는다
                        seen[0] = event;
                    }
                };
                org.bukkit.Bukkit.getPluginManager().registerEvents(listener, this.plugin);
                try {
                    final int used = armorDamage(target);
                    near(lost(target), seen[0].getFinalDamage());
                    // 내구도는 max(1, 피해/4) 만큼 한 번만 줄어든다
                    final double dealt = damage < 0 ? DAMAGE : damage;
                    check(armorDamage(target) - used <= Math.max(1, (int) (dealt / 4)), "armor durability " + used + " -> " + armorDamage(target));
                } finally {
                    HandlerList.unregisterAll(listener);
                }
                return null;
            });
        }
        this.hit(kind + " cancelled", target, () -> {
            final int[] calls = new int[1];
            this.on(DamageStage.ARMOR, hit -> calls[0]++);
            final Listener listener = new Listener() {
                @EventHandler
                public void onDamage(final EntityDamageEvent event) {
                    event.setCancelled(true);
                }
            };
            org.bukkit.Bukkit.getPluginManager().registerEvents(listener, this.plugin);
            try {
                near(0, lost(target));
            } finally {
                HandlerList.unregisterAll(listener);
            }
            same(0, calls[0]);
            return null;
        });
    }
}
