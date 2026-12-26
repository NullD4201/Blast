package apitest;

import com.mohistmc.youer.YouerConfig;
import com.mohistmc.youer.feature.EntityClear;
import com.mohistmc.youer.feature.ban.BanConfig;
import com.mohistmc.youer.feature.entitylimits.EntityLimitsConfig;
import java.io.DataInputStream;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipFile;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.entity.Zombie;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.view.AnvilView;
import org.bukkit.plugin.java.JavaPlugin;

/** blast-config 의 부가 기능과 내장 명령어. 명령어를 모두 켠 서버에서만 실행한다. */
final class SettingsChecks extends Checks {

    SettingsChecks(final JavaPlugin plugin) {
        super(plugin);
    }

    static boolean available() {
        return Bukkit.getCommandMap().getCommand("warps") != null;
    }

    private <E extends Event> E next(final Class<E> type, final Body body) throws Exception {
        final AtomicReference<E> seen = new AtomicReference<>();
        final Listener listener = new Listener() {
        };
        Bukkit.getPluginManager().registerEvent(type, listener, EventPriority.MONITOR, (ignored, event) -> {
            if (type.isInstance(event)) {
                seen.compareAndSet(null, type.cast(event));
            }
        }, this.plugin);
        try {
            body.run();
            this.untilTrue(() -> seen.get() != null);
            return seen.get();
        } finally {
            HandlerList.unregisterAll(listener);
        }
    }

    private void console(final String command) {
        Bukkit.getGlobalRegionScheduler().execute(this.plugin, () -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command));
    }

    private void command(final int bot, final String command) throws Exception {
        this.ask(bot, "command " + command);
    }

    private Location place(final int bot) throws Exception {
        final Player player = bot(bot);
        return this.on(player, player::getLocation);
    }

    private void arrives(final int bot, final Location target) throws Exception {
        this.untilTrue(() -> {
            final Location at = this.place(bot);
            return at.getWorld().equals(target.getWorld()) && Math.hypot(at.getX() - target.getX(), at.getZ() - target.getZ()) < 3.0;
        });
    }

    private long items(final Location at, final Material material) throws Exception {
        return this.at(at, () -> at.getWorld().getNearbyEntitiesByType(Item.class, at, 12, 40, 12).stream().filter(item -> item.getItemStack().getType() == material).count());
    }

    private void drop(final Location at) throws Exception {
        this.at(at, () -> {
            at.getChunk().addPluginChunkTicket(this.plugin);
            for (final Material material : List.of(Material.STONE, Material.DIAMOND)) {
                at.getWorld().dropItem(at, new ItemStack(material, 5)).setPickupDelay(10_000);
            }
            return null;
        });
    }

    private <T extends Entity> boolean spawns(final Location at, final Class<T> type) throws Exception {
        return this.at(at, () -> {
            final T entity = at.getWorld().spawn(at, type);
            final boolean valid = entity.isValid();
            entity.remove();
            return valid;
        });
    }

    /** 가진 아이템과 경험치가 어떻게 되는지 본다. 결과: 아이템 유지, 경험치 유지, 떨어진 경험치 */
    private String death() throws Exception {
        final Player player = bot(0);
        this.on(player, () -> {
            player.setGameMode(GameMode.SURVIVAL);
            player.getInventory().clear();
            player.getInventory().setItem(3, new ItemStack(Material.EMERALD, 7));
            player.getInventory().setHelmet(new ItemStack(Material.IRON_HELMET));
            player.setLevel(10);
            return null;
        });
        final PlayerDeathEvent event = this.next(PlayerDeathEvent.class, () -> this.on(player, () -> {
            player.setHealth(0.0);
            return null;
        }));
        final int dropped = event.getDrops().size();
        this.untilTrue(() -> this.on(player, () -> !player.isDead()));
        final String result = this.on(player, () -> {
            final boolean items = new ItemStack(Material.EMERALD, 7).equals(player.getInventory().getItem(3)) && player.getInventory().getHelmet() != null;
            check(items == (dropped == 0), "kept " + items + ", dropped " + dropped);
            final String text = items + " " + (player.getLevel() == 10) + " " + (event.shouldDropExperience() && event.getDroppedExp() > 0);
            player.getInventory().clear();
            player.setLevel(0);
            return text;
        });
        final Location at = this.place(0);
        this.at(at, () -> {
            at.getWorld().getNearbyEntities(at, 20, 20, 20, entity -> !(entity instanceof Player)).forEach(Entity::remove);
            return null;
        });
        return result;
    }

    private static void ban(final BanConfig type, final String... values) {
        type.put("", new ArrayList<>(List.of(values)));
    }

    @Override
    void run() throws Exception {
        final Player player = bot(0), other = bot(1);
        final World world = this.place(0).getWorld();
        final Location home = world.getSpawnLocation().toCenterLocation(), far = home.clone().add(3000, 0, 3000), farther = home.clone().add(-5000, 0, 2000);
        for (final Location at : List.of(home, far, farther)) {
            world.getChunkAtAsync(at).get();
            at.setY(this.at(at, () -> world.getHighestBlockYAt(at)) + 1);
        }
        for (final Player bot : List.of(player, other)) {
            this.on(bot, () -> {
                bot.setOp(true);
                return null;
            });
            this.teleport(bot, home);
        }

        this.clear(home, far);
        this.keepInventory(world);
        this.events(home, far);
        this.bans(home, world);
        this.backup(home);
        this.others();
        this.commands(home, far, farther);
    }

    private void clear(final Location home, final Location far) throws Exception {
        this.test("settings: entity.clear.item", () -> {
            this.drop(home);
            this.drop(far);
            YouerConfig.clear_item_whitelist = List.of("DIAMOND");
            EntityClear.run_item();
            for (final Location at : List.of(home, far)) {
                this.until(0L, () -> this.items(at, Material.STONE));
                same(1L, this.items(at, Material.DIAMOND));
            }
        });
        this.test("settings: entity.clear.monster", () -> {
            final List<Zombie> zombies = new ArrayList<>();
            for (final Location at : List.of(home, far)) {
                zombies.add(this.at(at, () -> at.getWorld().spawn(at, Zombie.class, zombie -> zombie.setRemoveWhenFarAway(false))));
            }
            final Zombie named = this.at(far, () -> far.getWorld().spawn(far, Zombie.class, zombie -> {
                zombie.setCustomName("keep");
                zombie.setRemoveWhenFarAway(false);
            }));
            EntityClear.run_monster();
            this.untilTrue(() -> zombies.stream().noneMatch(Entity::isValid));
            check(named.isValid(), "a mob with a name was removed");
            this.on(named, () -> {
                named.remove();
                return null;
            });
        });
        for (final boolean console : new boolean[]{true, false}) {
            this.test("command: " + (console ? "/blast cleardropitem" : "/worlds cleardropitem"), () -> {
                this.drop(home);
                this.drop(far);
                if (console) {
                    this.console("blast cleardropitem " + home.getWorld().getName());
                } else {
                    this.command(0, "worlds cleardropitem");
                }
                for (final Location at : List.of(home, far)) {
                    this.until(0L, () -> this.items(at, Material.STONE));
                    this.until(0L, () -> this.items(at, Material.DIAMOND));
                }
            });
        }
        this.at(far, () -> far.getChunk().removePluginChunkTicket(this.plugin));
    }

    private void keepInventory(final World world) {
        final String own = "keepinventory." + world.getName();
        this.test("settings: keepinventory is off", () -> same("false false true", this.death()));
        this.test("settings: keepinventory.global", () -> {
            YouerConfig.keepinventory_global = true;
            try {
                same("true true false", this.death());
                YouerConfig.keepinventory_exp = false;
                same("true false true", this.death());
                YouerConfig.keepinventory_exp = true;
                YouerConfig.keepinventory_inventory = false;
                same("false true false", this.death());
            } finally {
                YouerConfig.keepinventory_global = false;
                YouerConfig.keepinventory_inventory = true;
                YouerConfig.keepinventory_exp = true;
            }
            check(!world.getGameRuleValue(GameRules.KEEP_INVENTORY), "the game rule was changed");
        });
        this.test("settings: keepinventory.<world>", () -> {
            YouerConfig.config.set(own + ".inventory", true);
            try {
                same("true false true", this.death());
            } finally {
                YouerConfig.config.set(own, null);
            }
        });
        this.test("settings: keepinventory.permission", () -> {
            final Player player = bot(0);
            YouerConfig.keepinventory_permission_enable = true;
            final var attachment = this.on(player, () -> player.addAttachment(this.plugin, YouerConfig.keepinventory_exp_permission, false));
            try {
                same("true false true", this.death());
            } finally {
                YouerConfig.keepinventory_permission_enable = false;
                this.on(player, () -> {
                    player.removeAttachment(attachment);
                    return null;
                });
            }
        });
    }

    private void events(final Location home, final Location far) {
        this.test("settings: events.explosion", () -> {
            final Location at = far.clone().add(8, 0, 8);
            YouerConfig.explosion = true;
            try {
                for (final boolean banned : new boolean[]{true, false}) {
                    YouerConfig.explosion = banned;
                    same(banned ? Material.GLASS : Material.AIR, this.at(at, () -> {
                        at.getBlock().getRelative(1, 0, 0).setType(Material.GLASS);
                        at.getWorld().createExplosion(at, 3F, true, true);
                        final Material left = at.getBlock().getRelative(1, 0, 0).getType();
                        return left == Material.FIRE ? Material.AIR : left;
                    }));
                }
            } finally {
                YouerConfig.explosion = false;
            }
        });
        this.test("settings: events.join_message, quit_message", () -> {
            final int pairs = Integer.getInteger("reconnectPairs", 1);
            check(pairs > 0, "reconnectPairs must be positive");
            for (int pair = 0; pair < pairs; pair++) {
                for (final boolean shown : new boolean[]{false, true}) {
                    YouerConfig.join_message = YouerConfig.quit_message = shown;
                    final Player before = bot(1);
                    final AtomicReference<PlayerJoinEvent> join = new AtomicReference<>();
                    final PlayerQuitEvent quit = this.next(PlayerQuitEvent.class, () ->
                        join.set(this.next(PlayerJoinEvent.class, () -> this.reconnect(1))));
                    check(quit.getPlayer() == before && join.get().getPlayer() == bot(1), "wrong session");
                    same(shown, quit.quitMessage() != null);
                    same(shown, join.get().joinMessage() != null);
                }
            }
        });
        this.test("settings: custom.no_villager", () -> {
            check(this.spawns(home, Villager.class), "not spawned without the setting");
            YouerConfig.custom_no_villager = true;
            try {
                check(!this.spawns(home, Villager.class), "a villager was spawned");
            } finally {
                YouerConfig.custom_no_villager = false;
            }
        });
        this.test("settings: custom.disabled_spawner", () -> {
            YouerConfig.custom_disabled_spawner = true;
            try {
                same(Material.AIR, this.at(far, () -> {
                    far.getBlock().setType(Material.SPAWNER);
                    return far.getBlock().getType();
                }));
            } finally {
                YouerConfig.custom_disabled_spawner = false;
            }
        });
        this.test("settings: anvilfix", () -> {
            for (final boolean fix : new boolean[]{true, false}) {
                YouerConfig.enchantment_fix = fix;
                final Player player = bot(0);
                same(fix ? 6 : 5, this.on(player, () -> {
                    final AnvilView view = (AnvilView) player.openAnvil(null, true);
                    for (int slot = 0; slot < 2; slot++) {
                        final ItemStack sword = new ItemStack(Material.DIAMOND_SWORD);
                        sword.addUnsafeEnchantment(Enchantment.SHARPNESS, 5);
                        view.getTopInventory().setItem(slot, sword);
                    }
                    ((org.bukkit.craftbukkit.inventory.view.CraftAnvilView) view).getHandle().slotsChanged(((org.bukkit.craftbukkit.inventory.CraftInventory) view.getTopInventory()).getInventory());
                    final ItemStack result = view.getTopInventory().getItem(2);
                    final int level = result == null ? 0 : result.getEnchantmentLevel(Enchantment.SHARPNESS);
                    view.getTopInventory().clear();
                    player.closeInventory();
                    return level;
                }));
            }
        });
    }

    private void bans(final Location home, final World world) {
        this.test("settings: bans.entity", () -> {
            YouerConfig.ban_entity_enable = true;
            ban(BanConfig.ENTITY, "minecraft:zombie");
            try {
                check(!this.spawns(home, Zombie.class), "a zombie was spawned");
                check(this.spawns(home, Villager.class), "another mob was not spawned");
                ban(BanConfig.ENTITY);
                YouerConfig.no_vanilla_entity_enable = true;
                YouerConfig.no_vanilla_entity_whitelist = List.of("minecraft:zombie");
                check(this.spawns(home, Zombie.class), "a mob of the whitelist was not spawned");
                check(!this.spawns(home, Villager.class), "a mob that is not in the whitelist was spawned");
            } finally {
                ban(BanConfig.ENTITY);
                YouerConfig.ban_entity_enable = YouerConfig.no_vanilla_entity_enable = false;
                YouerConfig.no_vanilla_entity_whitelist = List.of();
            }
        });
        this.test("settings: bans.block", () -> {
            YouerConfig.ban_block_enable = true;
            ban(BanConfig.BLOCK, "minecraft:tnt");
            try {
                final Location at = home.clone().add(0, 20, 0);
                same(List.of(Material.AIR, Material.STONE), this.at(at, () -> {
                    final List<Material> types = new ArrayList<>();
                    for (final Material material : List.of(Material.TNT, Material.STONE)) {
                        at.getBlock().setType(material);
                        types.add(at.getBlock().getType());
                    }
                    at.getBlock().setType(Material.AIR);
                    return types;
                }));
            } finally {
                ban(BanConfig.BLOCK);
                YouerConfig.ban_block_enable = false;
            }
        });
        final Callable<List<Material>> craft = () -> this.at(home, () -> {
            final List<Material> results = new ArrayList<>();
            for (final Material log : List.of(Material.OAK_LOG, Material.BIRCH_LOG)) {
                final ItemStack[] grid = new ItemStack[9];
                Arrays.fill(grid, ItemStack.empty());
                grid[0] = new ItemStack(log);
                results.add(Bukkit.craftItemResult(grid, world).getResult().getType());
            }
            return results;
        });
        this.test("settings: bans.recipe", () -> {
            same(List.of(Material.OAK_PLANKS, Material.BIRCH_PLANKS), craft.call());
            YouerConfig.ban_recipe_enable = true;
            this.command(0, "bans add recipe minecraft:oak_planks");
            try {
                this.until(List.of(Material.AIR, Material.BIRCH_PLANKS), craft);
            } finally {
                ban(BanConfig.RECIPE);
                YouerConfig.ban_recipe_enable = false;
            }
        });
        this.test("settings: bans.world", () -> {
            final World nether = Bukkit.getWorlds().stream().filter(entry -> entry.getEnvironment() == World.Environment.NETHER).findFirst().orElseThrow();
            final Location target = new Location(nether, 0.5, 200, 0.5);
            YouerConfig.ban_world_enable = true;
            this.command(1, "bans add world " + nether.getKey());
            try {
                this.untilTrue(() -> BanConfig.WORLD.has(nether.getKey().toString()));
                check(!bot(1).teleportAsync(target).get(), "the teleport succeeded");
                same(world, this.place(1).getWorld());
            } finally {
                ban(BanConfig.WORLD);
                YouerConfig.ban_world_enable = false;
            }
            this.teleport(bot(1), target);
            this.teleport(bot(1), home);
        });
        this.test("settings: bans.item, bans.enchantment", () -> {
            final Player player = bot(0);
            YouerConfig.ban_item_enable = YouerConfig.ban_enchantment_enable = true;
            ban(BanConfig.ITEM, "minecraft:birch_planks");
            ban(BanConfig.ENCHANTMENT, "minecraft:sharpness");
            try {
                check(com.mohistmc.youer.feature.ban.bans.BanItem.check(new ItemStack(Material.BIRCH_PLANKS)), "the item is not banned");
                same(0, this.on(player, () -> {
                    final ItemStack sword = new ItemStack(Material.DIAMOND_SWORD);
                    sword.addUnsafeEnchantment(Enchantment.SHARPNESS, 3);
                    return sword.getEnchantmentLevel(Enchantment.SHARPNESS);
                }));
            } finally {
                ban(BanConfig.ITEM);
                ban(BanConfig.ENCHANTMENT);
                YouerConfig.ban_item_enable = YouerConfig.ban_enchantment_enable = false;
            }
        });
        this.test("command: /entitylimits add", () -> {
            final Player player = bot(0);
            this.on(player, () -> {
                player.getInventory().setItemInMainHand(new ItemStack(Material.ZOMBIE_SPAWN_EGG));
                return null;
            });
            this.command(0, "entitylimits add 2");
            this.untilTrue(() -> EntityLimitsConfig.INSTANCE.hasWorld(world.getName()));
            final List<Zombie> zombies = this.at(home, () -> java.util.stream.IntStream.range(0, 5).mapToObj(i -> world.spawn(home, Zombie.class, zombie -> zombie.setAI(false))).toList());
            final long valid = zombies.stream().filter(Entity::isValid).count();
            this.command(0, "entitylimits");
            this.untilTrue(() -> !this.ask(0, "menu").equals("none"));
            this.ask(0, "close");
            EntityLimitsConfig.INSTANCE.remove(world.getName(), "minecraft:zombie");
            this.at(home, () -> {
                zombies.forEach(Entity::remove);
                return null;
            });
            same(2L, valid);
        });
    }

    private static List<File> backups() {
        final File[] files = new File("YouerBackups").listFiles();
        return files == null ? List.of() : Arrays.asList(files);
    }

    private void backup(final Location home) {
        this.test("command: /blast backupworld contains the latest changes", () -> {
            final Player player = bot(0);
            for (final File old : backups()) {
                old.delete();
            }
            final Location at = home.clone().add(0, 30, 0);
            this.at(at, () -> {
                at.getBlock().setType(Material.SEA_LANTERN);
                return null;
            });
            this.on(player, () -> {
                player.getInventory().setItem(5, new ItemStack(Material.NETHER_STAR, 13));
                return null;
            });
            this.console("blast backupworld");
            final AtomicReference<File> file = new AtomicReference<>();
            this.untilTrue(() -> {
                for (final File backup : backups()) {
                    try (ZipFile ignored = new ZipFile(backup)) {
                        file.set(backup);
                        return true;
                    } catch (final java.util.zip.ZipException unfinished) {
                        return false;
                    }
                }
                return false;
            });
            final Path dir = Files.createTempDirectory("blast-backup");
            try (ZipFile zip = new ZipFile(file.get())) {
                final String region = "r." + (at.getBlockX() >> 9) + "." + (at.getBlockZ() >> 9) + ".mca";
                boolean block = false, item = false;
                for (final var entry : java.util.Collections.list(zip.entries())) {
                    if (entry.getName().endsWith(player.getUniqueId() + ".dat")) {
                        item = net.minecraft.nbt.NbtIo.readCompressed(zip.getInputStream(entry), net.minecraft.nbt.NbtAccounter.unlimitedHeap()).toString().contains("minecraft:nether_star");
                    } else if (entry.getName().endsWith("region/" + region) && !entry.getName().contains("nether") && !entry.getName().contains("the_end")) {
                        final Path copy = dir.resolve(region);
                        Files.copy(zip.getInputStream(entry), copy, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                        final var info = new net.minecraft.world.level.chunk.storage.RegionStorageInfo("backup", net.minecraft.world.level.Level.OVERWORLD, "chunk");
                        try (var chunks = new net.minecraft.world.level.chunk.storage.RegionFile(info, copy, dir, false);
                             DataInputStream in = chunks.getChunkDataInputStream(new net.minecraft.world.level.ChunkPos(at.getBlockX() >> 4, at.getBlockZ() >> 4))) {
                            block |= in != null && net.minecraft.nbt.NbtIo.read(in).toString().contains("minecraft:sea_lantern");
                        }
                    }
                }
                check(block, "the block is missing");
                check(item, "the item of the player is missing");
            } finally {
                try (var files = Files.walk(dir)) {
                    files.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
                }
            }
            check(((CraftWorld) at.getWorld()).isAutoSave(), "saving was not turned on again");
        });
    }

    private void others() {
        this.test("settings: settings without a use are removed from blast.yml", () -> {
            for (final String path : List.of("threadpriority", "player_modlist_blacklist", "events.fire_tick", "custom.lava_speed")) {
                check(!YouerConfig.config.contains(path), path);
            }
            check(YouerConfig.config.contains("events.explosion"), "events.explosion is missing");
        });
        this.test("settings: neoforge.bukkitpermissionshandler", () -> {
            final var node = net.neoforged.neoforge.common.NeoForgeMod.USE_SELECTORS_PERMISSION;
            final Player player = bot(0);
            this.on(player, () -> {
                final var handle = ((org.bukkit.craftbukkit.entity.CraftPlayer) player).getHandle();
                final boolean normal = net.neoforged.neoforge.server.permission.PermissionAPI.getPermission(handle, node);
                for (final boolean allowed : new boolean[]{true, false}) {
                    final var attachment = player.addAttachment(this.plugin, node.getNodeName(), allowed);
                    same(allowed, net.neoforged.neoforge.server.permission.PermissionAPI.getPermission(handle, node));
                    player.removeAttachment(attachment);
                }
                same(normal, net.neoforged.neoforge.server.permission.PermissionAPI.getPermission(handle, node));
                same(node.getDefaultResolver().resolve(handle, player.getUniqueId()), normal);
                return null;
            });
        });
        this.test("settings: backup_world.use_zstd, long paths", () -> {
            final Path file = Path.of("world", "data", "a".repeat(70), "b".repeat(60) + ".txt");
            Files.createDirectories(file.getParent());
            Files.writeString(file, "blast");
            YouerConfig.backup_world_use_zstd = true;
            try {
                com.mohistmc.youer.feature.WorldBackup.backup();
                final File backup = backups().stream().filter(entry -> entry.getName().endsWith(".tar.zst")).findFirst().orElseThrow();
                try (var in = new java.io.DataInputStream(new com.github.luben.zstd.ZstdInputStream(Files.newInputStream(backup.toPath())))) {
                    final byte[] header = new byte[512];
                    String found = null;
                    while (found == null) {
                        in.readFully(header);
                        if (header[0] == 0) break;
                        final int size = Integer.parseInt(new String(header, 124, 11), 8);
                        final byte[] content = in.readNBytes((size + 511) / 512 * 512);
                        final String prefix = new String(header, 345, 155).trim(), name = (prefix.isEmpty() ? "" : prefix + "/") + new String(header, 0, 100).trim();
                        if (name.equals("data/" + "a".repeat(70) + "/" + "b".repeat(60) + ".txt")) found = new String(content, 0, size);
                    }
                    same("blast", found);
                }
            } finally {
                YouerConfig.backup_world_use_zstd = false;
                Files.delete(file);
                Files.delete(file.getParent());
            }
        });
    }

    private void commands(final Location home, final Location far, final Location farther) {
        this.test("command: /warps set, tp, gui", () -> {
            this.teleport(bot(0), far);
            this.command(0, "warps set blasttest");
            this.untilTrue(() -> com.mohistmc.youer.feature.warps.WarpsConfig.INSTANCE.has("blasttest"));
            this.teleport(bot(0), farther);
            this.command(0, "warps tp blasttest");
            this.arrives(0, far);
            this.teleport(bot(0), farther);
            this.command(0, "warps gui");
            this.untilTrue(() -> !this.ask(0, "menu").equals("none"));
            this.ask(0, "click 0 0 0");
            this.arrives(0, far);
            this.ask(0, "close");
            this.teleport(bot(0), farther);
            this.console("warps tp Bot00 blasttest");
            this.arrives(0, far);
        });
        this.test("command: /back", () -> {
            this.teleport(bot(0), farther);
            this.command(0, "back");
            this.arrives(0, far);
        });
        this.test("command: /back after death", () -> {
            final Player player = bot(0);
            this.teleport(player, farther);
            this.on(player, () -> {
                player.setHealth(0.0);
                return null;
            });
            this.untilTrue(() -> this.on(player, () -> !player.isDead()));
            this.command(0, "back");
            this.arrives(0, farther);
        });
        this.test("command: /warps del", () -> {
            this.command(0, "warps del blasttest");
            this.untilTrue(() -> !com.mohistmc.youer.feature.warps.WarpsConfig.INSTANCE.has("blasttest"));
        });
        this.test("command: /tpa, /tpaccept, /tpadeny", () -> {
            this.teleport(bot(0), far);
            this.teleport(bot(1), farther);
            this.command(0, "tpa Bot01");
            this.untilTrue(() -> com.mohistmc.youer.feature.tpa.TpaComamands.tpa.containsKey(bot(1)));
            this.command(1, "tpadeny");
            this.untilTrue(() -> !com.mohistmc.youer.feature.tpa.TpaComamands.tpa.containsKey(bot(1)));
            this.command(0, "tpa Bot01");
            this.untilTrue(() -> com.mohistmc.youer.feature.tpa.TpaComamands.tpa.containsKey(bot(1)));
            this.command(1, "tpaccept");
            this.arrives(0, farther);
        });
        for (final String name : List.of("hide", "hideall", "vanish")) {
            this.test("command: /" + name, () -> {
                final boolean hidesOther = !name.equals("vanish"), hidden = !name.equals("hide");
                this.teleport(bot(0), far);
                this.command(0, name);
                this.untilTrue(() -> bot(0).canSee(bot(1)) != hidesOther && bot(1).canSee(bot(0)) != hidden);
                check(bot(0).canSee(bot(0)), "the player is hidden from themselves");
                this.command(0, name);
                this.untilTrue(() -> bot(0).canSee(bot(1)) && bot(1).canSee(bot(0)));
            });
        }
        this.test("command: /hat", () -> {
            final Player player = bot(0);
            this.on(player, () -> {
                player.getInventory().setHelmet(null);
                player.getInventory().setItemInOffHand(new ItemStack(Material.PUMPKIN));
                return null;
            });
            this.command(0, "hat");
            this.untilTrue(() -> this.on(player, () -> player.getInventory().getHelmet() != null && player.getInventory().getHelmet().getType() == Material.PUMPKIN
                && player.getInventory().getItemInOffHand().isEmpty()));
        });
        for (final String type : List.of("inventory", "enderchest")) {
            this.test("command: /openinv " + type, () -> {
                this.on(bot(1), () -> {
                    (type.equals("inventory") ? bot(1).getInventory() : bot(1).getEnderChest()).setItem(9, new ItemStack(Material.EMERALD, 5));
                    return null;
                });
                this.command(0, "openinv " + type + " Bot01");
                this.untilTrue(() -> !this.ask(0, "menu").equals("none"));
                this.ask(0, "click 9 0 1"); // 다른 region 에 있는 플레이어의 아이템을 가져온다
                this.untilTrue(() -> this.on(bot(0), () -> bot(0).getInventory().contains(Material.EMERALD, 5)));
                this.untilTrue(() -> this.on(bot(1), () -> !(type.equals("inventory") ? bot(1).getInventory() : bot(1).getEnderChest()).contains(Material.EMERALD)));
                this.ask(0, "close");
                this.on(bot(0), () -> {
                    bot(0).getInventory().clear();
                    return null;
                });
            });
        }
        this.test("command: /menus open", () -> {
            this.command(0, "menus open example");
            this.untilTrue(() -> !this.ask(0, "menu").equals("none"));
            this.ask(0, "click 4 0 0"); // 콘솔 명령어를 실행하는 단추
            this.untilTrue(() -> this.on(bot(0), () -> bot(0).getOpenInventory().getType() == org.bukkit.event.inventory.InventoryType.CRAFTING
                || bot(0).getOpenInventory().getType() == org.bukkit.event.inventory.InventoryType.CREATIVE));
            this.ask(0, "forget");
        });
        if (com.mohistmc.youer.feature.world.utils.ConfigByWorlds.config.contains("worlds.blastkept")) {
            this.test("command: a world of worlds.yml is loaded at the start", () -> {
                final World saved = Bukkit.getWorld("blastkept");
                check(saved != null, "the world is missing");
                this.teleport(bot(1), new Location(saved, 0.5, 100, 0.5));
                this.teleport(bot(1), home);
            });
        }
        this.test("command: /worlds create, tp, spawn, delete", () -> {
            this.command(0, "worlds create blastsettings");
            this.untilTrue(() -> !this.ask(0, "menu").equals("none"));
            this.ask(0, "click 0 0 0");
            final long end = System.nanoTime() + 30_000_000_000L;
            while (Bukkit.getWorld("blastsettings") == null && System.nanoTime() < end) {
                Thread.sleep(100);
            }
            check(Bukkit.getWorld("blastsettings") != null, "the world was not created");
            final File folder = Bukkit.getWorld("blastsettings").getWorldFolder(), main = home.getWorld().getWorldFolder();
            check(!main.getCanonicalFile().toPath().startsWith(folder.getCanonicalFile().toPath()), "the folder contains the main world: " + folder);
            this.command(0, "worlds tp blastsettings");
            this.untilTrue(() -> this.place(0).getWorld().getName().equals("blastsettings"));
            this.command(0, "worlds spawn");
            Thread.sleep(500);
            this.console("worlds tp Bot01 blastsettings");
            this.untilTrue(() -> this.place(1).getWorld().getName().equals("blastsettings"));
            this.command(0, "worlds delete blastsettings");
            this.untilTrue(() -> Bukkit.getWorld("blastsettings") == null);
            this.untilTrue(() -> this.place(0).getWorld().equals(home.getWorld()) && this.place(1).getWorld().equals(home.getWorld()));
            this.untilTrue(() -> !folder.exists());
            check(main.isDirectory() && new File("world/level.dat").isFile(), "the main world was damaged");
        });
        this.test("command: /shows, /dump, /items, /infos", () -> {
            for (final String command : List.of("shows entitys", "shows blockentitys", "items info", "infos", "blast playermods Bot01", "blast showp Bot01", "blast heal Bot01", "blast mods", "blast speed 3")) {
                this.command(0, command);
            }
            Thread.sleep(500);
            check(bot(0).isConnected(), "the player was disconnected");
            this.ask(0, "forget");
        });
    }
}
