package apitest;

import blast.api.BlastApi;
import blast.api.PlayerView;
import java.util.HashMap;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

final class ViewChecks extends Checks {

    ViewChecks(final JavaPlugin plugin) {
        super(plugin);
    }

    private static String block(final Location at) {
        return "block " + at.getBlockX() + " " + at.getBlockY() + " " + at.getBlockZ();
    }

    @Override
    void run() throws Exception {
        final BlastApi api = BlastApi.of(this.plugin);
        final Plugin second = Bukkit.getPluginManager().getPlugin("ApiSecond");
        final PlayerView view = api.view(bot(0));
        final PlayerView other = BlastApi.of(second).view(bot(0));
        final Location home = bot(0).getLocation();
        final Location at = home.clone().add(5, 3, 5).toBlockLocation();

        this.test("view: fake block for one player", () -> {
            view.setBlock(at, Material.DIAMOND_BLOCK.createBlockData());
            this.keepsSeeing(0, block(at), "diamond_block");
            same("none", this.ask(1, block(at)));
            same(Material.AIR, this.at(at, () -> at.getBlock().getType()));
            same(Material.DIAMOND_BLOCK, view.block(at).getMaterial());
        });
        this.test("view: real change stays hidden", () -> {
            this.at(at, () -> {
                at.getBlock().setType(Material.STONE);
                return null;
            });
            this.sees(1, block(at), "stone");
            this.keepsSeeing(0, block(at), "diamond_block");
        });
        this.test("view: section update", () -> {
            this.at(at, () -> {
                for (int i = 0; i < 3; i++) {
                    at.clone().add(0, i, 0).getBlock().setType(Material.GLASS);
                }
                return null;
            });
            this.sees(0, block(at.clone().add(0, 1, 0)), "glass");
            this.keepsSeeing(0, block(at), "diamond_block");
        });
        this.test("view: block outside of the simulation distance", () -> {
            final org.bukkit.World world = home.getWorld();
            final Location alone = home.clone().add(0, 0, 7000);
            final Location edge = alone.clone().add(5 * 16, 3, 0).toBlockLocation();
            final int distance = world.getSimulationDistance();
            Bukkit.getGlobalRegionScheduler().execute(this.plugin, () -> world.setSimulationDistance(2));
            try {
                this.teleport(bot(0), alone);
                this.until("BORDER", () -> this.at(edge, () -> edge.getChunk().getLoadLevel()).name());
                this.until("received", () -> this.ask(0, "chunks " + (edge.getBlockX() >> 4) + " " + (edge.getBlockZ() >> 4)).equals("0") ? "missing" : "received");
                this.at(edge, () -> {
                    edge.getBlock().setType(Material.STONE);
                    return null;
                });
                this.sees(0, block(edge), "stone");
            } finally {
                Bukkit.getGlobalRegionScheduler().execute(this.plugin, () -> world.setSimulationDistance(distance));
                this.teleport(bot(0), home);
            }
        });
        this.test("view: chunk is sent again", () -> {
            final String chunk = "chunks " + (at.getBlockX() >> 4) + " " + (at.getBlockZ() >> 4);
            final int before = Integer.parseInt(this.ask(0, chunk));
            this.teleport(bot(0), home.clone().add(1000, 0, 0));
            Thread.sleep(500);
            this.teleport(bot(0), home);
            this.untilTrue(() -> Integer.parseInt(this.ask(0, chunk)) > before);
            this.keepsSeeing(0, block(at), "diamond_block");
        });
        this.test("view: two plugins", () -> {
            other.setBlock(at, Material.GOLD_BLOCK.createBlockData());
            this.sees(0, block(at), "gold_block");
            other.resetBlock(at);
            this.keepsSeeing(0, block(at), "diamond_block");
        });
        this.test("view: reconnect", () -> {
            final Player old = bot(0);
            this.ask(0, "reconnect");
            this.untilTrue(() -> bot(0) != null && bot(0) != old && bot(0).isConnected());
            this.keepsSeeing(0, block(at), "diamond_block");
        });
        this.test("view: reset shows the real block", () -> {
            view.resetBlock(at);
            this.keepsSeeing(0, block(at), "glass");
            same(null, view.block(at));
        });
        this.test("view: remove older override first, keep other player independent", () -> {
            final PlayerView separate = api.view(bot(1));
            try {
                view.setBlock(at, Material.DIAMOND_BLOCK.createBlockData());
                other.setBlock(at, Material.GOLD_BLOCK.createBlockData());
                separate.setBlock(at, Material.EMERALD_BLOCK.createBlockData());
                this.sees(0, block(at), "gold_block");
                this.sees(1, block(at), "emerald_block");
                same(Material.DIAMOND_BLOCK, view.block(at).getMaterial());
                view.resetBlock(at);
                same(null, view.block(at));
                same(Material.GOLD_BLOCK, other.block(at).getMaterial());
                this.keepsSeeing(0, block(at), "gold_block");
                other.resetBlock(at);
                this.sees(0, block(at), "glass");
                this.sees(1, block(at), "emerald_block");
            } finally {
                view.resetBlock(at);
                other.resetBlock(at);
                separate.resetBlock(at);
            }
            this.sees(1, block(at), "glass");
        });
        this.test("view: same coordinates in two dimensions", () -> {
            final Player player = bot(1);
            final PlayerView separate = api.view(player);
            final Location origin = player.getLocation();
            final Location overworld = at.clone();
            overworld.setY(140);
            final Location nether = overworld.clone();
            nether.setWorld(Bukkit.getWorlds().stream().filter(world -> world.getEnvironment() == World.Environment.NETHER).findFirst().orElseThrow());
            try {
                separate.setBlock(overworld, Material.DIAMOND_BLOCK.createBlockData());
                separate.setBlock(nether, Material.GOLD_BLOCK.createBlockData());
                this.sees(1, block(overworld), "diamond_block");
                this.teleport(player, nether.clone().add(2, 2, 2));
                this.sees(1, block(nether), "gold_block");
                separate.resetBlock(nether);
                this.sees(1, block(nether), "air");
                same(null, separate.block(nether));
                same(Material.DIAMOND_BLOCK, separate.block(overworld).getMaterial());
            } finally {
                this.teleport(player, origin);
                separate.resetBlock(nether);
            }
            this.sees(1, block(overworld), "diamond_block");
            separate.resetBlock(overworld);
            this.sees(1, block(overworld), "air");
        });
        this.test("view: lookups and resets of absent blocks leave no index entries", () -> {
            final PlayerView separate = api.view(bot(1));
            final var views = blast.impl.PlayerViews.find(bot(1).getUniqueId());
            final var field = views.getClass().getDeclaredField("blocks");
            field.setAccessible(true);
            final Map<?, ?> blocks = (Map<?, ?>) field.get(views);
            for (int i = 0; i < 32; i++) {
                final Location missing = at.clone().add(i * 16, 0, 0);
                same(null, separate.block(missing));
                separate.resetBlock(missing);
            }
            synchronized (views) {
                same(0, blocks.size());
            }
        });
        this.test("view: many blocks", () -> {
            final Map<Location, BlockData> many = new HashMap<>();
            for (int i = 0; i < 4096; i++) {
                many.put(at.clone().add(i % 16, 10 + i / 256, i / 16 % 16), Material.EMERALD_BLOCK.createBlockData());
            }
            view.setBlocks(many);
            this.sees(0, block(at.clone().add(15, 25, 15)), "emerald_block");
            view.resetBlocks();
            this.sees(0, block(at.clone().add(15, 25, 15)), "air");
            this.sees(0, block(at.clone().add(0, 10, 0)), "air");
        });

        final Zombie zombie = this.at(home, () -> home.getWorld().spawn(home.clone().add(2, 0, 2), Zombie.class, mob -> {
            mob.setAI(false);
            mob.getEquipment().clear();
        }));
        this.test("view: hide entity", () -> {
            this.sees(0, "entity " + zombie.getEntityId(), "true");
            view.hide(zombie);
            this.keepsSeeing(0, "entity " + zombie.getEntityId(), "false");
            same("true", this.ask(1, "entity " + zombie.getEntityId()));
            check(view.isHidden(zombie) && !other.isHidden(zombie) && !bot(0).canSee(zombie), "state");
            other.hide(zombie);
            view.show(zombie);
            this.keepsSeeing(0, "entity " + zombie.getEntityId(), "false");
            other.show(zombie);
            this.keepsSeeing(0, "entity " + zombie.getEntityId(), "true");
        });
        this.test("view: hide player", () -> {
            final Player target = bot(1);
            this.sees(0, "entity " + target.getEntityId(), "true");
            view.hide(target);
            this.sees(0, "entity " + target.getEntityId(), "false");
            this.sees(0, "tab " + target.getUniqueId(), "false");
            final Player old = bot(0);
            this.ask(0, "reconnect");
            this.untilTrue(() -> bot(0) != null && bot(0) != old && bot(0).isConnected());
            this.keepsSeeing(0, "entity " + target.getEntityId(), "false");
            same("false", this.ask(0, "tab " + target.getUniqueId()));
            view.show(target);
            this.sees(0, "tab " + target.getUniqueId(), "true");
            this.keepsSeeing(0, "entity " + target.getEntityId(), "true");
        });
        this.test("view: plugin is disabled", () -> {
            final PlayerView last = BlastApi.of(second).view(bot(0));
            last.setBlock(at, Material.GOLD_BLOCK.createBlockData());
            last.hide(zombie);
            this.sees(0, block(at), "gold_block");
            this.sees(0, "entity " + zombie.getEntityId(), "false");
            final java.util.concurrent.CompletableFuture<Void> done = new java.util.concurrent.CompletableFuture<>();
            // region 틱은 청크를 보낼 때마다 플러그인의 상태를 확인하므로, 끄는 도중에도 다른 스레드가 기다리지 않아야 한다
            final java.util.concurrent.atomic.AtomicBoolean answered = new java.util.concurrent.atomic.AtomicBoolean();
            final org.bukkit.event.Listener listener = new org.bukkit.event.Listener() {};
            Bukkit.getPluginManager().registerEvent(org.bukkit.event.server.PluginDisableEvent.class, listener, org.bukkit.event.EventPriority.NORMAL, (ignored, event) -> {
                final Thread reader = Thread.ofPlatform().daemon().start(() -> Bukkit.getPluginManager().isPluginEnabled("ApiTest"));
                try {
                    answered.set(reader.join(java.time.Duration.ofSeconds(2L)));
                } catch (final InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }, this.plugin);
            Bukkit.getGlobalRegionScheduler().execute(this.plugin, () -> {
                Bukkit.getPluginManager().disablePlugin(second);
                done.complete(null);
            });
            done.get(10, java.util.concurrent.TimeUnit.SECONDS);
            org.bukkit.event.HandlerList.unregisterAll(listener);
            check(answered.get(), "isPluginEnabled waits while a plugin is disabled");
            this.sees(0, block(at), "glass");
            this.sees(0, "entity " + zombie.getEntityId(), "true");
            try {
                last.setBlock(at, Material.GOLD_BLOCK.createBlockData());
                check(false, "a disabled plugin can still use the API");
            } catch (final IllegalStateException expected) {
                // 꺼진 플러그인은 등록할 수 없다
            }
        });
        this.on(zombie, () -> {
            zombie.remove();
            return null;
        });
    }
}
