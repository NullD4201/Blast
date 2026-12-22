package blastdemo;

import blast.api.BlastApi;
import blast.api.BlockBatch;
import blast.api.ChunkAccess;
import blast.api.CustomMobs;
import blast.api.DamageStage;
import blast.api.EventCause;
import blast.api.Hologram;
import blast.api.Menus;
import blast.api.PlayerView;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** Every feature is a part of the command /demo, so that it can be tried in the game. */
public final class BlastDemo extends JavaPlugin {

    private static final List<String> FEATURES = List.of(
        "menu", "pages", "input", "block", "hide", "look", "hologram", "guard", "armor", "cause", "break3", "fill", "undo", "chunks", "storage", "regions", "reset"
    );

    private BlastApi api;
    private CustomMobs.CustomMob<Zombie> guard;
    private final Map<UUID, BlockBatch.Run> batches = new ConcurrentHashMap<>();
    private final Map<UUID, Hologram> holograms = new ConcurrentHashMap<>();
    private final java.util.Set<UUID> armored = ConcurrentHashMap.newKeySet();

    @Override
    public void onEnable() {
        this.api = BlastApi.of(this);
        this.guard = this.api.mobs().create(new NamespacedKey(this, "guard"), Zombie.class)
            .name(Component.text("Guard", NamedTextColor.GOLD))
            .attribute(Attribute.MAX_HEALTH, 40)
            .attribute(Attribute.SCALE, 1.5)
            .equipment(EquipmentSlot.HEAD, new ItemStack(Material.GOLDEN_HELMET))
            .setup(Zombie::setAdult)
            .ai((mob, ai) -> {
                // a guard never attacks villagers or turtles, and does not walk through water
                ai.removeGoals(goal -> goal.target() && !goal.name().toLowerCase(Locale.ROOT).contains("hurt"));
                ai.setPathCost(blast.api.PathKind.WATER, -1.0F);
            })
            .drops((mob, drops) -> {
                drops.clear();
                drops.add(new ItemStack(Material.EMERALD, 2));
            })
            .register();
        // players with "/demo armor" receive half of the damage after their real armor was applied
        this.api.damage().on(DamageStage.ARMOR, context -> {
            if (this.armored.contains(context.entity().getUniqueId())) {
                context.setDamage(context.damage() / 2);
            }
        });
    }

    @Override
    public List<String> onTabComplete(final CommandSender sender, final Command command, final String label, final String[] args) {
        return args.length == 1 ? FEATURES.stream().filter(name -> name.startsWith(args[0])).toList() : List.of();
    }

    @Override
    public boolean onCommand(final CommandSender sender, final Command command, final String label, final String[] args) {
        if (!(sender instanceof final Player player) || args.length != 1 || !FEATURES.contains(args[0])) {
            sender.sendMessage("/demo " + String.join("|", FEATURES));
            return true;
        }
        final PlayerView view = this.api.view(player);
        final Location at = player.getLocation();
        switch (args[0]) {
            case "menu" -> this.menu(player);
            case "pages" -> this.pages(player);
            case "input" -> this.api.menus().input(player, Component.text("Your text"), "Blast", text -> text.isBlank() ? Component.text("Empty") : null)
                .thenAccept(text -> player.sendMessage(text.map(value -> "You wrote: " + value).orElse("Cancelled")));
            case "block" -> {
                final Block block = player.getTargetBlockExact(10);
                if (block != null) {
                    view.setBlock(block.getLocation(), Material.DIAMOND_BLOCK.createBlockData());
                    player.sendMessage("Only you see a diamond block");
                }
            }
            case "hide" -> this.target(player, view::hide);
            case "look" -> this.target(player, entity -> {
                view.glow(entity, true);
                view.name(entity, Component.text("Only you see this", NamedTextColor.AQUA));
                view.equipment(entity, EquipmentSlot.HEAD, new ItemStack(Material.DIAMOND_HELMET));
            });
            case "hologram" -> {
                final Hologram old = this.holograms.put(player.getUniqueId(), view.hologram(at.clone().add(0, 2.5, 0), Component.text("Hello " + player.getName(), NamedTextColor.GREEN)));
                if (old != null) {
                    old.remove();
                }
            }
            case "guard" -> this.guard.spawn(at);
            case "armor" -> player.sendMessage("Half damage: " + (this.armored.add(player.getUniqueId()) || !this.armored.remove(player.getUniqueId())));
            case "cause" -> player.sendMessage("This command: " + EventCause.current());
            case "break3" -> {
                final AtomicInteger count = new AtomicInteger();
                this.api.on(BlockBreakEvent.class).where(event -> event.getPlayer().equals(player)).ignoreCancelled().limit(3).expire(Duration.ofMinutes(1))
                    .run(event -> player.sendMessage("Broken: " + count.incrementAndGet() + "/3 " + event.getBlock().getType().getKey()));
                player.sendMessage("Break 3 blocks within a minute");
            }
            case "fill" -> this.fill(player, at.getBlockX(), at.getBlockY() + 20, at.getBlockZ());
            case "undo" -> {
                final BlockBatch.Run run = this.batches.remove(player.getUniqueId());
                if (run == null || !run.result().isDone()) {
                    player.sendMessage("Nothing to undo");
                } else {
                    run.undo().result().thenAccept(result -> player.sendMessage("Restored " + result.changed() + " blocks"));
                }
            }
            case "chunks" -> {
                final AtomicInteger diamonds = new AtomicInteger();
                this.api.chunks().load(at, 2, ChunkAccess.Priority.HIGH).thenAccept(chunks -> chunks.forEach(chunk -> {
                    for (int x = 0; x < 16; x++) {
                        for (int z = 0; z < 16; z++) {
                            for (int y = chunk.getWorld().getMinHeight(); y < 16; y++) {
                                if (chunk.getBlock(x, y, z).getType() == Material.DEEPSLATE_DIAMOND_ORE) {
                                    diamonds.incrementAndGet();
                                }
                            }
                        }
                    }
                }).whenComplete((done, error) -> {
                    chunks.close();
                    player.sendMessage(error == null ? "Diamond ores nearby: " + diamonds : "Failed: " + error);
                }));
            }
            case "storage" -> {
                final Block block = player.getTargetBlockExact(10);
                if (block == null) {
                    return true;
                }
                player.sendMessage("Block: " + this.api.mods().id(block.getBlockData()));
                this.api.mods().items(block, BlockFace.UP).ifPresent(items -> player.sendMessage("Slots: " + items.slots() + ", diamonds that fit: "
                    + items.insert(new ItemStack(Material.DIAMOND, 64), true)));
                this.api.mods().fluids(block, null).ifPresent(fluids -> player.sendMessage("Fluid: " + fluids.fluid(0) + " " + fluids.amount(0) + " mB"));
                this.api.mods().energy(block, null).ifPresent(energy -> player.sendMessage("Energy: " + energy.amount() + "/" + energy.capacity()));
            }
            case "regions" -> this.api.regions().in(player.getWorld()).forEach(region -> player.sendMessage(String.format(Locale.ROOT,
                "Region at chunk %d %d: %.1f TPS, %.2f ms, %d players, %d entities, %d chunks", region.centerChunkX(), region.centerChunkZ(),
                region.tps(), region.tickMillis(), region.players(), region.entities(), region.chunks())));
            case "reset" -> {
                view.reset();
                this.holograms.remove(player.getUniqueId());
            }
            default -> throw new AssertionError(args[0]);
        }
        return true;
    }

    private void target(final Player player, final java.util.function.Consumer<Entity> action) {
        final Entity entity = player.getTargetEntity(15);
        if (entity == null) {
            player.sendMessage("Look at an entity");
        } else {
            action.accept(entity);
        }
    }

    private void menu(final Player player) {
        final AtomicInteger clicks = new AtomicInteger();
        final Menus.Menu menu = this.api.menus().chest(Component.text("Blast Demo"), 3);
        menu.button(11, named(Material.APPLE, "Heal"), click -> click.player().heal(20))
            .button(13, named(Material.CLOCK, "Clicks: 0"), click -> menu.item(13, named(Material.CLOCK, "Clicks: " + clicks.incrementAndGet())))
            .button(15, named(Material.BARRIER, "Close"), click -> menu.close(click.player()))
            .onClose(closed -> closed.sendMessage("Menu closed"))
            .open(player);
    }

    private void pages(final Player player) {
        final List<Menus.Button> buttons = new ArrayList<>();
        for (final Material material : Material.values()) {
            if (!material.isLegacy() && material.isItem() && !material.isAir()) {
                buttons.add(new Menus.Button(new ItemStack(material), click -> click.player().getInventory().addItem(new ItemStack(material))));
            }
        }
        this.api.menus().paged(Component.text("All items"), 6).content(buttons).open(player);
    }

    private void fill(final Player player, final int x, final int y, final int z) {
        final BlockBatch.Run run = this.api.blocks(player.getWorld()).fill(x - 50, y, z - 50, x + 50, y + 5, z + 50, Material.GLASS.createBlockData()).undoable().start();
        this.batches.put(player.getUniqueId(), run);
        final var progress = this.api.tasks().repeat(player, 5, 5, () -> player.sendActionBar(Component.text(Math.round(run.progress() * 100) + "%")));
        run.result().thenAccept(result -> {
            progress.cancel();
            player.sendMessage("Changed " + result.changed() + " blocks. /demo undo restores them");
        });
    }

    private static ItemStack named(final Material material, final String name) {
        final ItemStack item = new ItemStack(material);
        item.editMeta(meta -> meta.itemName(Component.text(name)));
        return item;
    }
}
