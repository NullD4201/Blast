package apitest;

import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.bukkit.Location;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.LivingEntity;
import org.bukkit.plugin.java.JavaPlugin;

/** NMS 클래스를 상속한 몹과 메뉴 */
final class NmsChecks extends Checks {

    NmsChecks(final JavaPlugin plugin) {
        super(plugin);
    }

    static final class Guard extends Zombie {
        final AtomicInteger goalTicks = new AtomicInteger(), ticks = new AtomicInteger(), hits = new AtomicInteger();

        Guard(final ServerLevel level) {
            super(EntityTypes.ZOMBIE, level);
            this.getAttribute(Attributes.MAX_HEALTH).setBaseValue(80.0);
            this.setHealth(80.0F);
        }

        @Override
        protected void registerGoals() {
            this.goalSelector.addGoal(0, new Goal() {
                @Override
                public boolean canUse() {
                    return true;
                }

                @Override
                public void tick() {
                    Guard.this.goalTicks.incrementAndGet();
                }
            });
        }

        @Override
        public void tick() {
            super.tick();
            this.ticks.incrementAndGet();
        }

        @Override
        public boolean hurtServer(final ServerLevel level, final DamageSource source, final float damage) {
            this.hits.incrementAndGet();
            return super.hurtServer(level, source, damage / 2.0F);
        }
    }

    static final class Shop extends AbstractContainerMenu {
        final AtomicInteger clicks = new AtomicInteger(), removed = new AtomicInteger();
        final SimpleContainer items = new SimpleContainer(9);

        Shop(final int id, final Inventory inventory) {
            super(MenuType.GENERIC_9x1, id);
            this.items.setItem(4, new ItemStack(Items.DIAMOND, 3));
            for (int i = 0; i < 9; i++) {
                this.addSlot(new Slot(this.items, i, 0, 0));
            }
            for (int i = 0; i < 36; i++) {
                this.addSlot(new Slot(inventory, i, 0, 0));
            }
        }

        @Override
        public void clicked(final int slot, final int button, final ContainerInput input, final Player player) {
            if (slot == 4) {
                this.clicks.incrementAndGet(); // 물건을 꺼낼 수 없는 단추
                return;
            }
            super.clicked(slot, button, input, player);
        }

        @Override
        public ItemStack quickMoveStack(final Player player, final int slot) {
            return ItemStack.EMPTY;
        }

        @Override
        public boolean stillValid(final Player player) {
            return true;
        }

        @Override
        public void removed(final Player player) {
            super.removed(player);
            this.removed.incrementAndGet();
        }
    }

    @Override
    void run() throws Exception {
        final Location place = bot(0).getLocation().add(3, 0, 0);
        this.test("gate: tasks of all schedulers", () -> {
            final java.util.concurrent.Callable<Boolean> held = blast.gate.CompatGate::isHeld;
            final boolean expected = !mode.equals("api-parallel");
            same(expected, this.at(place, held));
            same(expected, this.on(bot(0), held));
            final java.util.concurrent.CompletableFuture<Boolean> repeated = new java.util.concurrent.CompletableFuture<>();
            bot(0).getScheduler().run(this.plugin, task -> repeated.complete(blast.gate.CompatGate.isHeld()), null);
            same(expected, repeated.get(5, java.util.concurrent.TimeUnit.SECONDS));
        });
        final Guard[] guard = new Guard[1];
        this.test("nms mob", () -> {
            this.at(place, () -> {
                guard[0] = new Guard(((CraftWorld) place.getWorld()).getHandle());
                guard[0].setPos(place.getX(), place.getY(), place.getZ());
                guard[0].setPersistenceRequired();
                check(guard[0].level().addFreshEntity(guard[0]), "not added");
                return null;
            });
            this.sees(0, "entity " + guard[0].getId(), "true");
            this.untilTrue(() -> guard[0].ticks.get() > 20 && guard[0].goalTicks.get() > 5);
            final LivingEntity bukkit = (LivingEntity) guard[0].getBukkitEntity();
            this.on(bukkit, () -> {
                near(80, bukkit.getHealth());
                bukkit.damage(20);
                same(1, guard[0].hits.get());
                check(bukkit.getHealth() > 69 && bukkit.getHealth() < 80, "health " + bukkit.getHealth());
                bukkit.remove();
                return null;
            });
            this.sees(0, "entity " + guard[0].getId(), "false");
        });
        this.test("nms menu", () -> {
            final CraftPlayer player = (CraftPlayer) bot(0);
            final Shop[] shop = new Shop[1];
            this.on(player, () -> player.getHandle().openMenu(new SimpleMenuProvider((id, inventory, owner) -> shop[0] = new Shop(id, inventory), Component.literal("NmsShop"))));
            this.untilTrue(() -> this.ask(0, "menu").contains("NmsShop"));
            this.ask(0, "click 4 0 0");
            this.ask(0, "click 4 0 1");
            this.until(2, () -> shop[0].clicks.get());
            same(3, shop[0].items.getItem(4).getCount());
            this.ask(0, "close");
            this.until(1, () -> shop[0].removed.get());
            this.on(player, () -> {
                check(player.getHandle().containerMenu == player.getHandle().inventoryMenu, "still open");
                return null;
            });
        });
    }
}
