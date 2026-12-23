package apitest;

import com.destroystokyo.paper.event.player.PlayerTeleportEndGatewayEvent;
import io.papermc.paper.event.entity.EntityPortalReadyEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.EndGateway;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPortalEvent;
import org.bukkit.event.entity.EntityPortalExitEvent;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.PortalCreateEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

/** 포털로 이동할 때 플러그인과 모드가 받는 이벤트 */
final class PortalEventChecks extends Checks {

    private static final List<Class<? extends Event>> TYPES = List.of(
        EntityPortalReadyEvent.class, PlayerPortalEvent.class, EntityPortalEvent.class, PortalCreateEvent.class, PlayerTeleportEvent.class,
        PlayerTeleportEndGatewayEvent.class, EntityTeleportEvent.class, EntityPortalExitEvent.class, PlayerChangedWorldEvent.class
    );

    private final List<String> seen = Collections.synchronizedList(new ArrayList<>());
    private int place;

    PortalEventChecks(final JavaPlugin plugin) {
        super(plugin);
    }

    private static boolean nether(final Entity entity) {
        final net.minecraft.world.entity.Entity handle = ((CraftEntity) entity).getHandle();
        return handle.netherPortalLogicAsync(handle.blockPosition());
    }

    private static boolean end(final Entity entity) {
        final net.minecraft.world.entity.Entity handle = ((CraftEntity) entity).getHandle();
        return handle.endPortalLogicAsync(handle.blockPosition());
    }

    /** 발생한 이벤트를 차례대로 기록하고, 플러그인과 모드가 하는 일을 대신한다. */
    private void during(final Consumer<Event> plugin, final Consumer<EntityTravelToDimensionEvent> mod, final Body body) throws Exception {
        this.seen.clear();
        final Listener listener = new Listener() {
        };
        for (final Class<? extends Event> type : TYPES) {
            Bukkit.getPluginManager().registerEvent(type, listener, EventPriority.NORMAL, (ignored, event) -> {
                if (event.getClass() == type) { // 상위 이벤트의 목록에도 등록된다
                    if (event instanceof final org.bukkit.event.entity.EntityEvent other && !(other.getEntity() instanceof Player) && !(other.getEntity() instanceof Pig)) {
                        // 포털이 생길 때 떨어진 아이템 등이 뒤이어 이동하기도 한다
                        return;
                    }
                    if (event instanceof final PortalCreateEvent created && !(created.getEntity() instanceof Player) && !(created.getEntity() instanceof Pig)) {
                        return;
                    }
                    this.seen.add(type.getSimpleName());
                    plugin.accept(event);
                }
            }, this.plugin);
        }
        final Consumer<EntityTravelToDimensionEvent> travel = event -> {
            if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer || event.getEntity() instanceof net.minecraft.world.entity.animal.pig.Pig) {
                this.seen.add("travel");
                mod.accept(event);
            }
        };
        final Consumer<PlayerEvent.PlayerChangedDimensionEvent> changed = event -> this.seen.add("changed " + event.getFrom().identifier().getPath() + " " + event.getTo().identifier().getPath());
        NeoForge.EVENT_BUS.addListener(EntityTravelToDimensionEvent.class, travel);
        NeoForge.EVENT_BUS.addListener(PlayerEvent.PlayerChangedDimensionEvent.class, changed);
        try {
            body.run();
        } finally {
            HandlerList.unregisterAll(listener);
            NeoForge.EVENT_BUS.unregister(travel);
            NeoForge.EVENT_BUS.unregister(changed);
        }
    }

    private static <T extends Event> Consumer<Event> on(final Class<T> type, final Consumer<T> action) {
        return event -> {
            if (type.isInstance(event)) {
                action.accept(type.cast(event));
            }
        };
    }

    private static final Consumer<Event> NOTHING = event -> { };

    /** 시험마다 포털이 없는 새 위치 */
    private Location next(final Location home) {
        return home.clone().add(-300_000, 0, 20_000 * ++this.place);
    }

    private void inWorld(final Entity entity, final World.Environment environment) throws Exception {
        this.untilTrue(() -> this.on(entity, () -> entity.getWorld().getEnvironment() == environment));
    }

    private void stays(final Player player, final Location start) throws Exception {
        Thread.sleep(2500);
        check(this.on(player, () -> player.getWorld() == start.getWorld() && player.getLocation().distance(start) < 5.0), "the player has left");
    }

    @Override
    void run() throws Exception {
        final Player player = bot(1);
        final Location home = player.getLocation();
        final World overworld = home.getWorld();
        final World netherWorld = Bukkit.getWorlds().stream().filter(world -> world.getEnvironment() == World.Environment.NETHER).findFirst().orElseThrow();

        this.test("portal events: nether", () -> {
            final Location start = this.next(home);
            this.teleport(player, start);
            final AtomicReference<Location> exact = new AtomicReference<>();
            this.during(on(PlayerTeleportEvent.class, event -> {
                if (!(event instanceof PlayerPortalEvent)) {
                    exact.set(event.getTo().clone());
                    same(PlayerTeleportEvent.TeleportCause.NETHER_PORTAL, event.getCause());
                }
                check(event.getPlayer().getWorld() == overworld, "the player has already left");
            }), event -> { }, () -> {
                check(this.on(player, () -> nether(player)), "refused");
                this.inWorld(player, World.Environment.NETHER);
                Thread.sleep(200);
            });
            same(List.of("EntityPortalReadyEvent", "PlayerPortalEvent", "travel", "PortalCreateEvent", "PlayerTeleportEvent", "PlayerChangedWorldEvent", "changed overworld the_nether"), this.seen);
            check(this.on(player, () -> player.getLocation().distance(exact.get())) < 2.0, "not where the event said");
        });

        this.test("portal events: cancelled by each listener", () -> {
            for (final Class<? extends Event> type : List.of(EntityPortalReadyEvent.class, PlayerPortalEvent.class, PortalCreateEvent.class, PlayerTeleportEvent.class)) {
                final Location start = this.next(home);
                this.teleport(player, start);
                this.during(event -> {
                    if (event.getClass() == type) {
                        ((Cancellable) event).setCancelled(true);
                    }
                }, event -> { }, () -> {
                    this.on(player, () -> nether(player));
                    this.stays(player, start);
                });
                same(type.getSimpleName(), this.seen.getLast());
            }
            final Location start = this.next(home);
            this.teleport(player, start);
            this.during(NOTHING, event -> event.setCanceled(true), () -> {
                check(!this.on(player, () -> nether(player)), "not refused");
                this.stays(player, start);
            });
            same("travel", this.seen.getLast());
        });

        this.test("portal events: change the target", () -> {
            this.teleport(player, this.next(home));
            final Location other = new Location(netherWorld, 5_000, 60, 7_000);
            this.during(on(PlayerPortalEvent.class, event -> event.setTo(other)), event -> { }, () -> {
                check(this.on(player, () -> nether(player)), "refused");
                this.inWorld(player, World.Environment.NETHER);
            });
            check(this.on(player, () -> Math.hypot(player.getLocation().getX() - 5_000, player.getLocation().getZ() - 7_000)) < 40, "not at the other target");

            this.teleport(player, this.next(home));
            final Location exact = home.clone().add(7, 0, 7);
            this.during(on(PlayerTeleportEvent.class, event -> {
                if (event.getClass() == PlayerTeleportEvent.class) {
                    event.setTo(exact);
                }
            }), event -> { }, () -> {
                check(this.on(player, () -> nether(player)), "refused");
                this.untilTrue(() -> this.on(player, () -> player.getWorld() == overworld && player.getLocation().distance(exact) < 2.0));
            });
        });

        this.test("portal events: must not create a portal", () -> {
            final Location start = this.next(home);
            this.teleport(player, start);
            this.during(on(PlayerPortalEvent.class, event -> event.setCanCreatePortal(false)), event -> { }, () -> {
                this.on(player, () -> nether(player));
                this.stays(player, start);
            });
            same(List.of("EntityPortalReadyEvent", "PlayerPortalEvent", "travel"), this.seen);
        });

        this.test("portal events: other entities", () -> {
            final Location start = this.next(home);
            this.teleport(player, start);
            final Pig pig = this.at(start, () -> overworld.spawn(start, Pig.class, mob -> mob.setGravity(false)));
            for (final Class<? extends Event> type : List.of(EntityPortalReadyEvent.class, EntityPortalEvent.class, EntityTeleportEvent.class)) {
                this.during(event -> {
                    if (event.getClass() == type) {
                        ((Cancellable) event).setCancelled(true);
                    }
                }, event -> { }, () -> check(!this.on(pig, () -> nether(pig)), "not refused by " + type));
                same(type.getSimpleName(), this.seen.getLast());
            }
            this.during(on(EntityPortalExitEvent.class, event -> event.setAfter(new Vector(0, 0.25, 0))), event -> { }, () -> {
                check(this.on(pig, () -> nether(pig)), "refused");
                this.untilTrue(() -> this.seen.contains("EntityPortalExitEvent"));
                Thread.sleep(500);
            });
            same(List.of("EntityPortalReadyEvent", "EntityPortalEvent", "travel", "EntityTeleportEvent", "PortalCreateEvent", "EntityPortalExitEvent"), this.seen);
        });

        this.test("portal events: the end and back", () -> {
            this.teleport(player, home.clone().add(5, 0, 5));
            this.during(on(PlayerPortalEvent.class, event -> event.setCancelled(true)), event -> { }, () -> check(!this.on(player, () -> end(player)), "not refused"));
            this.during(NOTHING, event -> { }, () -> {
                check(this.on(player, () -> end(player)), "refused");
                this.inWorld(player, World.Environment.THE_END);
                Thread.sleep(200);
            });
            same(List.of("PlayerPortalEvent", "travel", "PortalCreateEvent", "PlayerTeleportEvent", "PlayerChangedWorldEvent", "changed overworld the_end"),
                this.seen.stream().toList());
            this.during(NOTHING, event -> event.setCanceled(true), () -> check(!this.on(player, () -> end(player)), "not refused"));
            this.during(NOTHING, event -> { }, () -> {
                check(this.on(player, () -> end(player)), "refused");
                this.inWorld(player, World.Environment.NORMAL);
                Thread.sleep(300);
            });
            same(List.of("travel", "PlayerChangedWorldEvent"), this.seen);
        });

        this.test("portal events: end gateway", () -> {
            final World theEnd = Bukkit.getWorlds().stream().filter(world -> world.getEnvironment() == World.Environment.THE_END).findFirst().orElseThrow();
            final Location start = new Location(theEnd, 3000.5, 100, 0.5), exit = new Location(theEnd, 6000, 100, 0), other = new Location(theEnd, 9000.5, 100, 0.5);
            this.teleport(player, start);
            final Body enter = () -> this.on(player, () -> {
                start.getBlock().setType(Material.END_GATEWAY, false);
                final EndGateway state = (EndGateway) start.getBlock().getState();
                state.setExitLocation(exit);
                state.setExactTeleport(true);
                state.update(true, false);
                final net.minecraft.world.entity.Entity handle = ((CraftEntity) player).getHandle();
                return ((net.minecraft.world.level.block.EndGatewayBlock) net.minecraft.world.level.block.Blocks.END_GATEWAY)
                    .portalAsync((net.minecraft.server.level.ServerLevel) handle.level(), handle, handle.blockPosition());
            });
            this.during(on(PlayerTeleportEndGatewayEvent.class, event -> event.setCancelled(true)), event -> { }, () -> {
                enter.run();
                this.stays(player, start);
            });
            same(java.util.Set.of("PlayerTeleportEndGatewayEvent"), java.util.Set.copyOf(this.seen)); // 관문은 2초마다 다시 작동한다
            this.during(on(PlayerTeleportEndGatewayEvent.class, event -> event.setTo(other)), event -> { }, () -> {
                enter.run();
                this.untilTrue(() -> this.on(player, () -> player.getLocation().distance(other) < 3.0));
            });
        });

        this.test("portal events: another world without a portal", () -> {
            this.during(NOTHING, event -> { }, () -> {
                this.teleport(player, new Location(netherWorld, 5_000, 140, 7_000));
                Thread.sleep(200);
            });
            check(this.seen.contains("PlayerChangedWorldEvent") && this.seen.contains("changed the_end the_nether"), this.seen);
        });
        this.teleport(player, home);
        this.teleports(player, home, netherWorld);
        this.teleport(player, home);
        this.modPortals(player, home, netherWorld);
        this.teleport(player, home);
    }

    private interface Destination {
        net.minecraft.world.level.portal.TeleportTransition find(net.minecraft.server.level.ServerLevel level, net.minecraft.world.entity.Entity entity);
    }

    /** 바닐라의 Portal 만 구현한 모드 포털 */
    private record ModPortal(Destination destination) implements net.minecraft.world.level.block.Portal {
        @Override
        public net.minecraft.world.level.portal.TeleportTransition getPortalDestination(
            final net.minecraft.server.level.ServerLevel level, final net.minecraft.world.entity.Entity entity, final net.minecraft.core.BlockPos pos
        ) {
            return this.destination.find(level, entity);
        }
    }

    /** 네더 포털을 상속해 목적지만 바꾼 모드 포털 */
    private static final class ModNetherPortal extends net.minecraft.world.level.block.NetherPortalBlock {
        static volatile Destination destination;

        private ModNetherPortal() {
            super(null);
        }

        @Override
        public net.minecraft.world.level.portal.TeleportTransition getPortalDestination(
            final net.minecraft.server.level.ServerLevel level, final net.minecraft.world.entity.Entity entity, final net.minecraft.core.BlockPos pos
        ) {
            return destination.find(level, entity);
        }

        @Override
        public int getPortalTransitionTime(final net.minecraft.server.level.ServerLevel level, final net.minecraft.world.entity.Entity entity) {
            return 0;
        }
    }

    /** 다음 틱에 포털을 이용한다. */
    private void enter(final Entity entity, final net.minecraft.world.level.block.Portal portal) throws Exception {
        this.on(entity, () -> {
            final net.minecraft.world.entity.Entity handle = ((CraftEntity) entity).getHandle();
            handle.setPortalCooldown(0);
            handle.portalProcess = null;
            handle.setAsInsidePortal(portal, handle.blockPosition());
            return null;
        });
    }

    private static net.minecraft.world.level.portal.TeleportTransition transition(final Location to, final Consumer<net.minecraft.world.entity.Entity> arrived) {
        return new net.minecraft.world.level.portal.TeleportTransition(
            ((org.bukkit.craftbukkit.CraftWorld) to.getWorld()).getHandle(), new net.minecraft.world.phys.Vec3(to.getX(), to.getY(), to.getZ()),
            net.minecraft.world.phys.Vec3.ZERO, 30.0F, 10.0F, arrived::accept
        );
    }

    private void modPortals(final Player player, final Location home, final World netherWorld) throws Exception {
        final List<String> arrivals = Collections.synchronizedList(new ArrayList<>());
        final Consumer<net.minecraft.world.entity.Entity> arrived = entity ->
            arrivals.add(entity.level().dimension().identifier().getPath() + " " + ca.spottedleaf.moonrise.common.util.TickThread.isTickThreadFor(entity));
        final List<String> toNether = List.of("travel", "PlayerTeleportEvent", "PlayerChangedWorldEvent", "changed overworld the_nether");

        this.test("mod portals: another world", () -> {
            final Location to = new Location(netherWorld, 300.5, 100, 60_000.5);
            this.during(NOTHING, event -> { }, () -> {
                this.enter(player, new ModPortal((level, entity) -> {
                    // 많은 모드가 반대편을 찾으면서 포털이나 바닥을 만든다
                    final net.minecraft.server.level.ServerLevel other = ((org.bukkit.craftbukkit.CraftWorld) netherWorld).getHandle();
                    for (final net.minecraft.core.BlockPos pos : net.minecraft.core.BlockPos.betweenClosed(298, 99, 59_998, 302, 102, 60_002)) {
                        other.setBlockAndUpdate(pos, (pos.getY() == 99 ? net.minecraft.world.level.block.Blocks.OBSIDIAN : net.minecraft.world.level.block.Blocks.AIR).defaultBlockState());
                    }
                    return transition(to, arrived);
                }));
                this.inWorld(player, World.Environment.NETHER);
                Thread.sleep(500);
            });
            same(toNether, this.seen);
            same(List.of("the_nether true"), arrivals);
            check(this.on(player, () -> player.getLocation().distance(to)) < 1.0, "not at the target");
            same(Material.OBSIDIAN, this.at(to, () -> to.clone().add(0, -1, 0).getBlock().getType()));
        });
        this.teleport(player, home);

        this.test("mod portals: a subclass of a vanilla portal", () -> {
            arrivals.clear();
            final Location to = this.next(home);
            ModNetherPortal.destination = (level, entity) -> transition(to, arrived);
            final java.lang.reflect.Field field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            // 블록은 서버가 시작한 뒤에 만들 수 없다
            final ModNetherPortal portal = (ModNetherPortal) ((sun.misc.Unsafe) field.get(null)).allocateInstance(ModNetherPortal.class);
            this.during(NOTHING, event -> { }, () -> {
                this.enter(player, portal);
                this.untilTrue(() -> !this.seen.isEmpty() && !arrivals.isEmpty());
            });
            same(List.of("travel", "PlayerTeleportEvent"), this.seen);
            same(List.of("overworld true"), arrivals);
            check(this.on(player, () -> player.getWorld() == home.getWorld() && player.getLocation().distance(to) < 5.0), "not at the target");
        });
        this.teleport(player, home);

        this.test("mod portals: near", () -> {
            arrivals.clear();
            final Location to = home.clone().add(4, 0, 0);
            this.enter(player, new ModPortal((level, entity) -> transition(to, arrived)));
            this.untilTrue(() -> !arrivals.isEmpty());
            check(this.on(player, () -> player.getLocation().distance(to)) < 1.0, "not at the target");
            this.teleport(player, home);
        });

        this.test("mod portals: no destination and cancelled", () -> {
            arrivals.clear();
            final java.util.concurrent.atomic.AtomicInteger asked = new java.util.concurrent.atomic.AtomicInteger();
            this.during(NOTHING, event -> { }, () -> {
                this.enter(player, new ModPortal((level, entity) -> {
                    asked.incrementAndGet();
                    return null;
                }));
                this.untilTrue(() -> asked.get() > 0);
                Thread.sleep(300);
            });
            same(List.of(), this.seen);
            same(1, asked.get());
            final ModPortal portal = new ModPortal((level, entity) -> transition(new Location(netherWorld, 300, 100, 70_000), arrived));
            this.during(on(PlayerTeleportEvent.class, event -> event.setCancelled(true)), event -> { }, () -> {
                this.enter(player, portal);
                this.untilTrue(() -> this.seen.contains("PlayerTeleportEvent"));
            });
            this.during(NOTHING, event -> event.setCanceled(true), () -> {
                this.enter(player, portal);
                this.untilTrue(() -> this.seen.contains("travel"));
                Thread.sleep(1000);
            });
            same(List.of("travel"), this.seen);
            same(List.of(), arrivals);
            check(this.on(player, () -> player.getWorld() == home.getWorld() && player.getLocation().distance(home) < 2.0), "the player has left");
        });

        this.test("mod portals: other entities", () -> {
            arrivals.clear();
            final Pig pig = this.at(home, () -> home.getWorld().spawn(home, Pig.class, mob -> mob.setGravity(false)));
            this.during(NOTHING, event -> { }, () -> {
                this.enter(pig, new ModPortal((level, entity) -> transition(new Location(netherWorld, 300, 100, 60_000), arrived)));
                this.untilTrue(() -> !arrivals.isEmpty());
            });
            same(List.of("travel", "EntityTeleportEvent", "EntityPortalExitEvent"), this.seen);
            same(List.of("the_nether true"), arrivals);
        });
    }

    /** 포털이 아닌 비동기 순간이동 */
    private void teleports(final Player player, final Location home, final World netherWorld) throws Exception {
        final AtomicReference<PlayerTeleportEvent> last = new AtomicReference<>();
        final Consumer<Event> remember = on(PlayerTeleportEvent.class, last::set);

        this.test("teleport events: near, far and another world", () -> {
            for (final Location to : List.of(home.clone().add(6, 0, 0), this.next(home), new Location(netherWorld, 200, 140, 40_000))) {
                this.during(remember, event -> { }, () -> {
                    this.teleport(player, to);
                    Thread.sleep(200);
                });
                same(to.getWorld() == netherWorld ? List.of("travel", "PlayerTeleportEvent", "PlayerChangedWorldEvent", "changed overworld the_nether") : List.of("travel", "PlayerTeleportEvent"), this.seen);
                same(to, last.get().getTo());
                same(PlayerTeleportEvent.TeleportCause.PLUGIN, last.get().getCause());
            }
            this.teleport(player, home);
        });

        this.test("teleport events: cancelled by a plugin and by a mod", () -> {
            for (final Location to : List.of(home.clone().add(6, 0, 0), this.next(home), new Location(netherWorld, 200, 140, 50_000))) {
                this.during(on(PlayerTeleportEvent.class, event -> event.setCancelled(true)), event -> { }, () -> {
                    check(!player.teleportAsync(to).get(10, java.util.concurrent.TimeUnit.SECONDS), "it succeeded");
                    check(this.on(player, () -> player.getWorld() == home.getWorld() && player.getLocation().distance(home) < 2.0), "the player has left");
                });
            }
            this.during(NOTHING, event -> event.setCanceled(true), () ->
                check(!player.teleportAsync(new Location(netherWorld, 200, 140, 50_000)).get(10, java.util.concurrent.TimeUnit.SECONDS), "it succeeded"));
            same(List.of("travel"), this.seen);
        });

        this.test("teleport events: change the target", () -> {
            final Location other = this.next(home);
            this.during(on(PlayerTeleportEvent.class, event -> event.setTo(other)), event -> { }, () -> this.teleport(player, home.clone().add(6, 0, 0)));
            same(List.of("travel", "PlayerTeleportEvent"), this.seen);
            check(this.on(player, () -> player.getLocation().distance(other) < 2.0), "not at the other target");
            this.teleport(player, home);
        });

        this.test("teleport events: spectate", () -> {
            final Pig pig = this.at(home, () -> home.getWorld().spawn(home.clone().add(5, 0, 0), Pig.class, mob -> {
                mob.setAI(false);
                mob.setGravity(false);
            }));
            final org.bukkit.GameMode mode = this.on(player, player::getGameMode);
            this.on(player, () -> {
                player.setGameMode(org.bukkit.GameMode.SPECTATOR);
                return null;
            });
            for (final boolean cancel : new boolean[] {true, false}) {
                this.during(remember.andThen(on(PlayerTeleportEvent.class, event -> event.setCancelled(cancel))), event -> { }, () -> {
                    this.on(player, () -> {
                        player.setSpectatorTarget(pig);
                        return null;
                    });
                    Thread.sleep(700);
                });
                same(List.of("travel", "PlayerTeleportEvent"), this.seen);
                same(PlayerTeleportEvent.TeleportCause.SPECTATE, last.get().getCause());
                same(!cancel, this.on(player, () -> pig.equals(player.getSpectatorTarget()) && player.getLocation().distance(pig.getLocation()) < 1.0));
            }
            this.on(player, () -> {
                player.setSpectatorTarget(null);
                player.setGameMode(mode);
                return null;
            });
            this.on(pig, () -> {
                pig.remove();
                return null;
            });
            this.teleport(player, home);
        });

        this.test("teleport events: a cancelled one keeps a waiting one", () -> {
            final Location far = this.next(home);
            this.during(on(PlayerTeleportEvent.class, event -> event.setCancelled(event.getTo().distance(home) < 100)), event -> { }, () -> {
                final java.util.concurrent.CompletableFuture<Boolean>[] results = this.on(player, () -> new java.util.concurrent.CompletableFuture[] {
                    player.teleportAsync(far), player.teleportAsync(home.clone().add(6, 0, 0))
                });
                check(!results[1].get(10, java.util.concurrent.TimeUnit.SECONDS), "the cancelled one succeeded");
                check(results[0].get(10, java.util.concurrent.TimeUnit.SECONDS), "the waiting one failed");
            });
            this.teleport(player, home);
        });

        this.test("teleport events: other entities", () -> {
            final Pig pig = this.at(home, () -> home.getWorld().spawn(home, Pig.class, mob -> mob.setAI(false)));
            final Location to = home.clone().add(3, 0, 0), other = home.clone().add(0, 0, 3);
            this.during(on(EntityTeleportEvent.class, event -> event.setCancelled(true)), event -> { }, () -> check(!pig.teleportAsync(to).get(10, java.util.concurrent.TimeUnit.SECONDS), "it succeeded"));
            this.during(on(EntityTeleportEvent.class, event -> event.setTo(other)), event -> { }, () -> this.teleport(pig, to));
            same(List.of("travel", "EntityTeleportEvent"), this.seen);
            check(this.on(pig, () -> pig.getLocation().distance(other) < 1.0), "not at the other target");
            this.on(pig, () -> {
                pig.remove();
                return null;
            });
        });

        this.test("teleport events: command", () -> {
            for (final boolean cancel : new boolean[] {true, false}) {
                final Location to = home.clone().add(9, 0, 0);
                this.during(remember.andThen(on(PlayerTeleportEvent.class, event -> event.setCancelled(cancel))), event -> { }, () -> {
                    Bukkit.getGlobalRegionScheduler().execute(this.plugin, () -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(),
                        "minecraft:tp Bot01 " + to.getX() + " " + to.getY() + " " + to.getZ()));
                    this.untilTrue(() -> this.seen.contains("PlayerTeleportEvent"));
                    Thread.sleep(300);
                });
                same(List.of("travel", "PlayerTeleportEvent"), this.seen);
                same(PlayerTeleportEvent.TeleportCause.COMMAND, last.get().getCause());
                same(!cancel, this.on(player, () -> player.getLocation().distance(to) < 2.0));
            }
        });

        this.test("teleport events: ender pearl", () -> {
            final Location before = this.on(player, player::getLocation);
            this.during(remember.andThen(on(PlayerTeleportEvent.class, event -> event.setCancelled(true))), event -> { }, () -> {
                this.on(player, () -> player.launchProjectile(org.bukkit.entity.EnderPearl.class, new Vector(0.8, 0.1, 0)));
                this.untilTrue(() -> this.seen.contains("PlayerTeleportEvent"));
                Thread.sleep(200);
            });
            same(List.of("travel", "PlayerTeleportEvent"), this.seen);
            same(PlayerTeleportEvent.TeleportCause.ENDER_PEARL, last.get().getCause());
            check(this.on(player, () -> player.getLocation().distance(before) < 1.0), "the player has left");
        });
    }
}
