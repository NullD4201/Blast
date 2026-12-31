package apitest;

import blast.api.Cause;
import blast.api.EventCause;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.data.type.Repeater;
import org.bukkit.entity.Player;
import org.bukkit.entity.Skeleton;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Zombie;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

final class CauseChecks extends Checks {

    CauseChecks(final JavaPlugin plugin) {
        super(plugin);
    }

    private static String text(final EventCause cause) {
        return cause.toString();
    }

    /** 이벤트가 발생할 때의 원인을 기록한다. */
    private <T extends Event> AtomicReference<EventCause> watch(final Class<T> type, final Listener listener, final java.util.function.Predicate<T> filter) {
        final AtomicReference<EventCause> result = new AtomicReference<>();
        Bukkit.getPluginManager().registerEvent(type, listener, EventPriority.MONITOR, (ignored, event) -> {
            if (type.isInstance(event) && filter.test(type.cast(event))) {
                result.compareAndSet(null, EventCause.current());
            }
        }, this.plugin);
        return result;
    }

    private void cause(final String name, final Body body) {
        this.test("cause: " + name, body);
        HandlerList.unregisterAll(this.plugin);
    }

    private void set(final Location at, final Material material) throws Exception {
        this.at(at, () -> {
            at.getBlock().setType(material);
            return null;
        });
    }

    private static String pos(final Location at) {
        return at.getBlockX() + " " + at.getBlockY() + " " + at.getBlockZ();
    }

    @Override
    void run() throws Exception {
        final Player player = bot(0);
        final Listener listener = new Listener() { };
        final Location at = player.getLocation().add(1, 0, 2).toBlockLocation();

        this.cause("unknown", () -> same("unknown", text(EventCause.current())));
        this.cause("player breaks a block", () -> {
            this.set(at, Material.DIRT);
            this.on(player, () -> {
                player.getInventory().setItemInMainHand(new ItemStack(Material.IRON_SHOVEL));
                return null;
            });
            final AtomicReference<EventCause> later = new AtomicReference<>();
            final var seen = this.watch(BlockBreakEvent.class, listener, event -> {
                if (event.getBlock().getLocation().equals(at)) {
                    Bukkit.getRegionScheduler().runDelayed(this.plugin, at, task -> later.set(EventCause.current()), 3L);
                    return true;
                }
                return false;
            });
            this.ask(0, "dig " + pos(at));
            this.untilTrue(() -> later.get() != null);
            same("[PLAYER(Bot00), ITEM(minecraft:iron_shovel)]", text(seen.get()));
            same(player, seen.get().player().orElseThrow());
            same(Material.IRON_SHOVEL, seen.get().last(Cause.Kind.ITEM).orElseThrow().item().getType());
            same(text(seen.get()), text(later.get())); // 예약한 작업에도 전달된다
        });
        this.cause("player lights TNT", () -> {
            this.set(at, Material.TNT);
            this.on(player, () -> {
                player.getInventory().setItemInMainHand(new ItemStack(Material.FLINT_AND_STEEL));
                return null;
            });
            final var seen = this.watch(EntityExplodeEvent.class, listener, event -> {
                event.setCancelled(true);
                return true;
            });
            this.ask(0, "use " + pos(at));
            this.untilTrue(() -> seen.get() != null);
            same("[PLAYER(Bot00), ITEM(minecraft:flint_and_steel), ENTITY(minecraft:tnt)]", text(seen.get()));
        });
        this.cause("redstone over several ticks", () -> {
            final Location base = at.clone().add(0, 0, 3);
            this.at(base, () -> {
                base.getBlock().setType(Material.STONE);
                for (int i = 1; i <= 2; i++) {
                    base.clone().add(i, -1, 0).getBlock().setType(Material.STONE);
                }
                final Repeater repeater = (Repeater) Material.REPEATER.createBlockData();
                repeater.setFacing(org.bukkit.block.BlockFace.WEST);
                repeater.setDelay(4);
                base.clone().add(1, 0, 0).getBlock().setBlockData(repeater);
                base.clone().add(2, 0, 0).getBlock().setType(Material.TNT);
                final org.bukkit.block.data.type.Switch button = (org.bukkit.block.data.type.Switch) Material.STONE_BUTTON.createBlockData();
                button.setAttachedFace(org.bukkit.block.data.FaceAttachable.AttachedFace.FLOOR);
                base.clone().add(0, 1, 0).getBlock().setBlockData(button);
                return null;
            });
            this.on(player, () -> {
                player.getInventory().setItemInMainHand(null);
                return null;
            });
            final var seen = this.watch(EntitySpawnEvent.class, listener, event -> event.getEntity() instanceof TNTPrimed);
            this.watch(EntityExplodeEvent.class, listener, event -> {
                event.setCancelled(true);
                return true;
            });
            this.ask(0, "use " + pos(base.clone().add(0, 1, 0)));
            this.untilTrue(() -> seen.get() != null);
            final List<Cause> causes = seen.get().all();
            same("PLAYER(Bot00)", causes.getFirst().toString());
            check(causes.stream().anyMatch(cause -> cause.id().equals("minecraft:repeater")
                && base.clone().add(1, 0, 0).equals(cause.location())), causes);
            this.at(base, () -> { // 다음 시험을 방해하지 않도록 폭발하기 전에 없앤다
                base.getNearbyEntitiesByType(TNTPrimed.class, 10).forEach(org.bukkit.entity.Entity::remove);
                return null;
            });
        });
        this.cause("command", () -> {
            final var seen = this.watch(EntitySpawnEvent.class, listener, event -> event.getEntity() instanceof Zombie);
            this.on(player, () -> {
                player.setOp(true);
                player.performCommand("summon zombie ~ ~ ~1 {NoAI:1b}");
                return null;
            });
            this.untilTrue(() -> seen.get() != null);
            // 명령어를 실행한 작업은 이 플러그인의 것이다
            same("[PLUGIN(ApiTest), COMMAND(summon zombie ~ ~ ~1 {NoAI:1b})]", text(seen.get()));
        });
        this.cause("command and chat of a player", () -> { // 서버는 두 패킷을 틱 스레드 밖에서 받는다
            final var typed = this.watch(org.bukkit.event.player.PlayerCommandPreprocessEvent.class, listener, event -> true);
            final var seen = this.watch(EntitySpawnEvent.class, listener, event -> event.getEntity() instanceof Zombie
                && event.getEntity().getEntitySpawnReason() == org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.COMMAND);
            final var chat = this.watch(io.papermc.paper.event.player.AsyncChatEvent.class, listener, event -> true);
            this.ask(0, "command summon zombie ~ ~ ~1 {NoAI:1b}");
            this.untilTrue(() -> seen.get() != null);
            same("[PLAYER(Bot00)]", text(typed.get()));
            same("[PLAYER(Bot00), COMMAND(summon zombie ~ ~ ~1 {NoAI:1b})]", text(seen.get()));
            same("ok", this.ask(0, "chat hello"));
            this.untilTrue(() -> chat.get() != null);
            same("[PLAYER(Bot00)]", text(chat.get()));
        });
        this.cause("entities of a plugin", () -> {
            final var spawned = this.watch(EntitySpawnEvent.class, listener, event -> event.getEntity() instanceof Skeleton
                && event.getEntity().getEntitySpawnReason() == org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.CUSTOM);
            // The repeater test leaves a block at z+3 in the original firing line.
            // Keep both mobs in one chunk and above previous blocks and command summons.
            final Location range = new Location(at.getWorld(), (at.getBlockX() & ~15) + 8.5,
                at.getBlockY() + 6, (at.getBlockZ() & ~15) + 6.5);
            final Zombie target = this.at(range, () -> range.getWorld().spawn(range, Zombie.class, mob -> {
                mob.setAI(false);
                mob.setGravity(false);
                mob.setAdult();
                mob.getEquipment().clear();
            }));
            final var damaged = this.watch(EntityDamageEvent.class, listener, event -> event.getEntity().equals(target));
            final Skeleton skeleton = this.at(range, () -> {
                final Skeleton shooter = range.getWorld().spawn(range.clone().add(0, 0, 4), Skeleton.class, mob -> {
                    mob.setShouldBurnInDay(false);
                    mob.setGravity(false);
                    mob.getAttribute(org.bukkit.attribute.Attribute.MOVEMENT_SPEED).setBaseValue(0);
                    mob.getEquipment().setItemInMainHand(new ItemStack(Material.BOW));
                });
                shooter.setTarget(target);
                return shooter;
            });
            try {
                same("[PLUGIN(ApiTest)]", text(spawned.get()));
                this.untilTrue(() -> damaged.get() != null);
                same("[PLUGIN(ApiTest), ENTITY(minecraft:skeleton), ENTITY(minecraft:arrow)]", text(damaged.get()));
                same(skeleton, damaged.get().all().get(1).entity());
            } finally {
                this.at(range, () -> {
                    target.remove();
                    skeleton.remove();
                    return null;
                });
            }
        });
        this.cause("block", () -> {
            // 물이 흘러 용암에 닿으면 조약돌이 생긴다
            final Location lava = at.clone().add(0, 0, -6);
            final var seen = this.watch(BlockFormEvent.class, listener, event -> true);
            this.at(lava, () -> {
                lava.getBlock().setType(Material.LAVA);
                lava.clone().add(3, 0, 0).getBlock().setType(Material.WATER);
                return null;
            });
            this.untilTrue(() -> seen.get() != null);
            final Cause direct = seen.get().direct().orElseThrow();
            check(direct.kind() == Cause.Kind.BLOCK && direct.location() != null, seen.get());
            same(Cause.Kind.PLUGIN, seen.get().root().orElseThrow().kind());
        });
    }
}
