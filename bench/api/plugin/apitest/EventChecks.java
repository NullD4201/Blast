package apitest;

import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.entity.UniquelyIdentifyable;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.Event;
import net.neoforged.fml.util.thread.EffectiveSide;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.AnimalTameEvent;
import net.neoforged.neoforge.event.entity.living.MobSplitEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerRespawnPositionEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Parrot;
import org.bukkit.entity.Player;
import org.bukkit.entity.Slime;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** 모드에 전달되는 NeoForge 이벤트와 모드가 사용하는 바닐라 메서드 */
final class EventChecks extends Checks {

    EventChecks(final JavaPlugin plugin) {
        super(plugin);
    }

    /** 바닐라의 메서드를 재정의하는 탈것 */
    static final class Seat extends ArmorStand {
        final AtomicInteger left = new AtomicInteger();

        Seat(final ServerLevel level) {
            super(EntityTypes.ARMOR_STAND, level);
        }

        @Override
        protected void removePassenger(final Entity passenger) {
            super.removePassenger(passenger);
            this.left.incrementAndGet();
        }
    }

    private static <T extends Event> void during(final Class<T> type, final Consumer<T> listener, final Body body) throws Exception {
        NeoForge.EVENT_BUS.addListener(type, listener);
        try {
            body.run();
        } finally {
            NeoForge.EVENT_BUS.unregister(listener);
        }
    }

    private <T> T global(final java.util.concurrent.Callable<T> code) throws Exception {
        final CompletableFuture<T> result = new CompletableFuture<>();
        Bukkit.getGlobalRegionScheduler().execute(this.plugin, () -> {
            try {
                result.complete(code.call());
            } catch (final Throwable thr) {
                result.completeExceptionally(thr);
            }
        });
        return result.get(30, TimeUnit.SECONDS);
    }

    private static ServerPlayer handle(final Player player) {
        return ((CraftPlayer) player).getHandle();
    }

    @Override
    void run() throws Exception {
        final Location place = bot(0).getLocation().add(4, 0, 0);
        final ServerLevel level = ((CraftWorld) place.getWorld()).getHandle();

        this.test("neoforge: threads are on the server side", () -> {
            check(this.at(place, () -> EffectiveSide.get().isServer()), "region thread");
            check(this.global(() -> EffectiveSide.get().isServer()), "global region thread");
        });

        this.test("neoforge: level load, save and unload", () -> {
            final List<String> events = new java.util.concurrent.CopyOnWriteArrayList<>();
            final Consumer<LevelEvent.Load> load = event -> events.add("load " + name(event));
            final Consumer<LevelEvent.Save> save = event -> events.add("save " + name(event));
            final Consumer<LevelEvent.Unload> unload = event -> events.add("unload " + name(event));
            final String world = "apievents";
            during(LevelEvent.Load.class, load, () -> during(LevelEvent.Save.class, save, () -> during(LevelEvent.Unload.class, unload, () -> {
                final World created = this.global(() -> Bukkit.createWorld(new WorldCreator(world).generateStructures(false)));
                same(List.of("load " + world), events.stream().filter(line -> line.endsWith(" " + world)).toList());
                check(this.global(() -> Bukkit.unloadWorld(created, true)), "not unloaded");
                this.until(List.of("load " + world, "save " + world, "unload " + world), () -> events.stream().filter(line -> line.endsWith(" " + world)).toList());
            })));
        });

        this.test("worlds: created by a region", () -> { // 플레이어의 명령어로 월드를 만드는 플러그인
            if (mode.contains("parallel")) return; // parallel 플러그인은 전역 스레드에서만 만들 수 있다
            final World created = this.at(place, () -> Bukkit.createWorld(new WorldCreator("apiregion").generateStructures(false)));
            final Location spawn = created.getSpawnLocation();
            check(this.at(spawn, () -> spawn.getBlock().getRelative(org.bukkit.block.BlockFace.DOWN).isSolid()), "no ground at " + spawn);
            this.teleport(bot(0), spawn);
            same(created, bot(0).getWorld());
            this.teleport(bot(0), place);
            check(this.at(place, () -> Bukkit.unloadWorld(created, false)), "not unloaded");
        });

        this.test("neoforge: respawn position and respawn", () -> {
            final Player player = bot(1);
            final Location target = place.clone().add(2, 0, 2);
            final AtomicInteger plugins = new AtomicInteger(), after = new AtomicInteger();
            final AtomicReference<Vec3> fromPlugin = new AtomicReference<>();
            final Listener listener = new Listener() {
                @EventHandler
                public void onRespawn(final PlayerRespawnEvent event) {
                    if (event.getPlayer().getUniqueId().equals(player.getUniqueId())) {
                        plugins.incrementAndGet();
                        event.setRespawnLocation(place);
                    }
                }
            };
            Bukkit.getPluginManager().registerEvents(listener, this.plugin);
            try {
                final Consumer<PlayerRespawnPositionEvent> position = event -> {
                    if (event.getEntity().getUUID().equals(player.getUniqueId())) {
                        fromPlugin.set(event.getTeleportTransition().position());
                        event.setTeleportTransition(new TeleportTransition(level, new Vec3(target.getX(), target.getY(), target.getZ()), Vec3.ZERO, 90.0F, 0.0F, TeleportTransition.DO_NOTHING));
                    }
                };
                final Consumer<PlayerEvent.PlayerRespawnEvent> respawned = event -> {
                    if (event.getEntity().getUUID().equals(player.getUniqueId()) && event.getEntity().isAlive()) {
                        after.incrementAndGet();
                    }
                };
                during(PlayerRespawnPositionEvent.class, position, () -> during(PlayerEvent.PlayerRespawnEvent.class, respawned, () -> {
                    this.on(player, () -> {
                        player.setHealth(0.0);
                        return null;
                    });
                    Thread.sleep(300);
                    this.on(player, () -> {
                        if (player.isDead()) {
                            player.spigot().respawn();
                        }
                        return null;
                    });
                    this.until(1, after::get);
                }));
            } finally {
                org.bukkit.event.HandlerList.unregisterAll(listener);
            }
            same(1, plugins.get());
            near(place.getX(), fromPlugin.get().x);
            this.untilTrue(() -> this.on(player, () -> !player.isDead() && player.getLocation().distance(target) < 3.0));
        });

        this.test("neoforge: ender pearl", () -> {
            final Player player = bot(0);
            final Location target = place.clone().add(6, 0, 0);
            final AtomicInteger landed = new AtomicInteger();
            final Consumer<EntityTeleportEvent.EnderPearl> listener = event -> {
                if (event.getPlayer().getUUID().equals(player.getUniqueId())) {
                    landed.incrementAndGet();
                    event.setTargetX(target.getX());
                    event.setTargetY(target.getY());
                    event.setTargetZ(target.getZ());
                    event.setAttackDamage(0.0F);
                }
            };
            during(EntityTeleportEvent.EnderPearl.class, listener, () -> {
                this.on(player, () -> player.launchProjectile(EnderPearl.class, new org.bukkit.util.Vector(0, -0.5, 0)));
                this.until(1, landed::get);
                this.untilTrue(() -> this.on(player, () -> player.getLocation().distance(target) < 2.0));
            });
        });

        this.test("neoforge: mob split", () -> {
            final AtomicInteger children = new AtomicInteger(-1);
            final Consumer<MobSplitEvent> listener = event -> {
                children.set(event.getChildren().size());
                event.getChildren().subList(1, event.getChildren().size()).clear();
            };
            during(MobSplitEvent.class, listener, () -> {
                final Slime slime = this.at(place, () -> (Slime) place.getWorld().spawn(place, Slime.class, mob -> {
                    mob.setSize(2);
                    mob.setAI(false);
                }));
                this.on(slime, () -> {
                    slime.setHealth(0.0);
                    return null;
                });
                this.untilTrue(() -> children.get() >= 2);
                this.untilTrue(() -> this.at(place, () -> place.getNearbyEntitiesByType(Slime.class, 6).stream().filter(mob -> mob.getSize() == 1).count() == 1L));
                this.at(place, () -> {
                    place.getNearbyEntitiesByType(Slime.class, 6).forEach(org.bukkit.entity.Entity::remove);
                    return null;
                });
            });
        });

        this.test("neoforge: parrot tame", () -> {
            final AtomicInteger calls = new AtomicInteger();
            final Player player = bot(0);
            final Consumer<AnimalTameEvent> listener = event -> {
                calls.incrementAndGet();
                event.setCanceled(true);
            };
            during(AnimalTameEvent.class, listener, () -> this.on(player, () -> {
                final Parrot parrot = (Parrot) player.getWorld().spawnEntity(player.getLocation(), EntityType.PARROT);
                final var mob = (net.minecraft.world.entity.animal.parrot.Parrot) ((CraftEntity) parrot).getHandle();
                final ServerPlayer owner = handle(player);
                for (int i = 0; i < 400; i++) {
                    owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.WHEAT_SEEDS));
                    mob.mobInteract(owner, InteractionHand.MAIN_HAND);
                }
                owner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                final boolean tamed = parrot.isTamed();
                parrot.remove();
                check(calls.get() > 0, "no event");
                check(!tamed, "tamed although the event was cancelled");
                return null;
            }));
        });

        this.test("vanilla: overridden removePassenger", () -> this.at(place, () -> {
            final Seat seat = new Seat(level);
            seat.setPos(place.getX(), place.getY(), place.getZ());
            check(level.addFreshEntity(seat), "not added");
            final org.bukkit.entity.Entity rider = place.getWorld().spawnEntity(place, EntityType.ARMOR_STAND);
            final AtomicBoolean cancel = new AtomicBoolean(true);
            final Listener listener = new Listener() {
                @EventHandler
                public void onDismount(final org.bukkit.event.entity.EntityDismountEvent event) {
                    event.setCancelled(cancel.get());
                }
            };
            Bukkit.getPluginManager().registerEvents(listener, this.plugin);
            try {
                check(seat.getBukkitEntity().addPassenger(rider), "not mounted");
                rider.leaveVehicle();
                same(0, seat.left.get());
                same(1, seat.getPassengers().size());
                cancel.set(false);
                rider.leaveVehicle();
                same(1, seat.left.get());
                same(0, seat.getPassengers().size());
            } finally {
                org.bukkit.event.HandlerList.unregisterAll(listener);
                rider.remove();
                seat.discard();
            }
            return null;
        }));

        this.test("vanilla: methods with the original return type", () -> {
            final Method get = original(EntityReference.class, "getEntity", UniquelyIdentifyable.class, net.minecraft.world.level.Level.class, Class.class);
            this.on(bot(0), () -> {
                final ServerPlayer player = handle(bot(0));
                same(player, get.invoke(EntityReference.of((Entity) player), player.level(), Entity.class));
                return null;
            });
            original(Entity.class, "handlePortal", void.class);
            original(net.minecraft.server.players.PlayerList.class, "remove", void.class, ServerPlayer.class);
            original(net.minecraft.world.level.dimension.end.EnderDragonFight.class, "tryRespawn", void.class);
        });

        this.test("vanilla: game rules of all worlds", () -> this.global(() -> {
            final MinecraftServer server = MinecraftServer.getServer();
            final boolean before = level.getGameRules().get(GameRules.ADVANCE_WEATHER);
            level.getGameRules().set(GameRules.ADVANCE_WEATHER, !before, server);
            for (final ServerLevel other : server.getAllLevels()) {
                same(!before, other.getGameRules().get(GameRules.ADVANCE_WEATHER));
            }
            level.getGameRules().set(GameRules.ADVANCE_WEATHER, before, server);
            return null;
        }));

        this.test("vanilla: entity manager", () -> this.on(bot(0), () -> {
            final ServerPlayer player = handle(bot(0));
            final var entities = player.level().entityManager;
            check(entities.isLoaded(player.getUUID()), "player is missing");
            same(player, entities.getEntityGetter().get(player.getId()));
            check(entities.areEntitiesLoaded(player.chunkPosition().pack()), "chunk is missing");
            check(!entities.areEntitiesLoaded(net.minecraft.world.level.ChunkPos.containing(new BlockPos(400_000, 0, 400_000)).pack()), "chunk is loaded");
            check(entities.getEntities(player.chunkPosition()).contains(player), "player is not in the chunk");
            return null;
        }));

        // 종료할 때의 이벤트는 서버 로그로 확인한다
        final AtomicInteger saved = new AtomicInteger(), unloaded = new AtomicInteger();
        final AtomicBoolean stopping = new AtomicBoolean();
        NeoForge.EVENT_BUS.addListener(ServerStoppingEvent.class, event -> {
            stopping.set(true);
            System.err.println("APISTOP stopping, plugin enabled " + this.plugin.isEnabled());
        });
        NeoForge.EVENT_BUS.addListener(LevelEvent.Save.class, event -> {
            if (stopping.get()) {
                System.err.println("APISTOP save " + saved.incrementAndGet());
            }
        });
        NeoForge.EVENT_BUS.addListener(LevelEvent.Unload.class, event -> System.err.println("APISTOP unload " + unloaded.incrementAndGet()));
    }

    private static String name(final LevelEvent event) {
        return ((ServerLevel) event.getLevel()).getWorld().getName();
    }

    private static Method original(final Class<?> owner, final String name, final Class<?> type, final Class<?>... parameters) {
        for (final Method method : owner.getDeclaredMethods()) {
            if (method.getName().equals(name) && method.getReturnType() == type && List.of(method.getParameterTypes()).equals(List.of(parameters))) {
                return method;
            }
        }
        throw new AssertionError(owner.getSimpleName() + "." + name + " is missing");
    }
}
