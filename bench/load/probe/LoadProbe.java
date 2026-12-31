package loadprobe;

import io.papermc.paper.threadedregions.RegionizedServer;
import io.papermc.paper.threadedregions.TickRegionScheduler.RegionScheduleHandle;
import java.util.Arrays;
import java.util.Locale;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Hopper;
import org.bukkit.inventory.ItemStack;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.plugin.java.JavaPlugin;

public final class LoadProbe extends JavaPlugin implements org.bukkit.event.Listener {
    private static final boolean CENSUS = Boolean.getBoolean("blast.bench.census");
    private static final boolean FIXED_MOBS = Boolean.getBoolean("blast.bench.fixedMobs");
    private static final int ROUTE_OFFSET = Boolean.getBoolean("blast.bench.shiftRoute") ? 1 : 0;
    private final java.util.concurrent.ConcurrentMap<String, java.util.concurrent.atomic.LongAdder> events =
        new java.util.concurrent.ConcurrentHashMap<>();

    @Override public void onEnable() {
        if (CENSUS) Bukkit.getPluginManager().registerEvents(this, this);
    }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true)
    public void spawn(org.bukkit.event.entity.CreatureSpawnEvent event) {
        count("spawn", event.getEntityType(), event.getSpawnReason().name());
    }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR)
    public void remove(org.bukkit.event.entity.EntityRemoveEvent event) {
        count("remove", event.getEntityType(), event.getCause().name());
    }

    private void count(String action, org.bukkit.entity.EntityType type, String reason) {
        events.computeIfAbsent(action + ":" + type.name() + ":" + reason,
            ignored -> new java.util.concurrent.atomic.LongAdder()).increment();
    }

    // The owning region thread reads only its own entities. World events are cumulative across regions.
    private void census(int sample, io.papermc.paper.threadedregions.RegionizedWorldData data) {
        var counts = new java.util.TreeMap<String, Integer>();
        for (var entity : data.getLocalEntities()) {
            String type = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
            String key = type + "/" + entity.spawnReason + "/" + (data.hasEntityTickingEntity(entity) ? "tick" : "idle");
            counts.merge(key, 1, Integer::sum);
        }
        var line = new StringBuilder("CENSUS ").append(sample).append(' ').append(data.getEntityCount())
            .append(' ').append(data.getChunkCount()).append(' ').append(data.getEntityTickingChunkCount());
        counts.forEach((key, n) -> line.append(' ').append(key).append('=').append(n));
        getLogger().info(line.toString());
        var totals = new StringBuilder("LIFECYCLE ").append(sample);
        new java.util.TreeMap<>(events).forEach((key, n) -> totals.append(' ').append(key).append('=').append(n.sum()));
        getLogger().info(totals.toString());
    }
    private int samples;
    private final java.util.Map<Long, Long> cpu = new java.util.HashMap<>();
    private long wall;

    private void workers(int sample) {
        var bean = java.lang.management.ManagementFactory.getThreadMXBean();
        if (!bean.isThreadCpuTimeSupported() || !bean.isThreadCpuTimeEnabled()) return;
        long now = System.nanoTime();
        if (cpu.isEmpty()) {
            for (var info : bean.getThreadInfo(bean.getAllThreadIds(), 0)) {
                if (info != null && info.getThreadName().startsWith("Folia Region Scheduler Thread #"))
                    cpu.put(info.getThreadId(), 0L);
            }
        }
        var deltas = new java.util.StringJoiner(",");
        for (var entry : cpu.entrySet()) {
            long current = bean.getThreadCpuTime(entry.getKey());
            deltas.add(Long.toString(current - entry.setValue(current)));
        }
        if (wall != 0) getLogger().info("WORKERS " + sample + " " + (now - wall) + " " + deltas);
        wall = now;
    }

    // Read only the owning region. The other endpoint supplies its own half if split.
    private void corridor(int sample, int hub, int stride) {
        var region = io.papermc.paper.threadedregions.TickRegionScheduler.getCurrentRegion();
        int shift = region.regioniser.sectionChunkShift;
        int start = ROUTE_OFFSET + stride;
        int z = ROUTE_OFFSET + stride * (1 + hub / 10);
        char[] line = new char[stride + 1];
        Arrays.fill(line, '.');
        var keys = region.getOwnedChunks();
        var occupied = new java.util.HashSet<Integer>();
        for (int i = 0; i < keys.size(); i++) {
            long key = keys.getLong(i);
            int cx = (int)key, cz = (int)(key >> 32);
            if ((cz >> shift) == (z >> shift)) occupied.add(cx >> shift);
            if (cz == z && cx >= start && cx <= start + stride) line[cx - start] = 'C';
        }
        for (int i = 0; i <= stride; i++) {
            if (line[i] != '.') continue;
            int x = i + start;
            if (occupied.contains(x >> shift)) line[i] = 'S';
            else {
                var owner = region.regioniser.getRegionAtUnsynchronised(x, z);
                if (owner == region) line[i] = 'E';
                else if (owner == null) line[i] = 'U';
            }
        }
        getLogger().info("PATHROW " + sample + " " + hub + " " + region.id + " " + new String(line));
    }
    // A separate 8x8 interior in the hub's chunk. No replacements: any loss invalidates the trial.
    private static final class Pen {
        private final org.bukkit.entity.Zombie[] mobs = new org.bukkit.entity.Zombie[20];
        private final int[] ages = new int[mobs.length];

        void create(org.bukkit.World world, int x, int z) {
            for (int dx = 5; dx <= 14; dx++) for (int dz = 5; dz <= 14; dz++) {
                boolean wall = dx == 5 || dx == 14 || dz == 5 || dz == 14;
                world.getBlockAt(x + dx, 199, z + dz).setType(Material.STONE, false);
                for (int y = 200; y <= 203; y++) {
                    world.getBlockAt(x + dx, y, z + dz).setType(wall || y == 203 ? Material.GLASS : Material.AIR, false);
                }
            }
            for (int i = 0; i < mobs.length; i++) {
                var location = new org.bukkit.Location(world, x + 6.5 + i % 5, 200, z + 6.5 + 2 * (i / 5));
                mobs[i] = world.spawn(location, org.bukkit.entity.Zombie.class,
                    org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.CUSTOM, false, mob -> {
                        mob.setRemoveWhenFarAway(false);
                        mob.setInvulnerable(true);
                        mob.setCanPickupItems(false);
                        mob.setAI(true);
                        mob.setAware(true);
                    });
                ages[i] = mobs[i].getTicksLived();
            }
        }

        void check(int sample, int hub, int x, int z, io.papermc.paper.threadedregions.RegionizedWorldData data) {
            int valid = 0, ticking = 0, advanced = 0;
            for (int i = 0; i < mobs.length; i++) {
                var mob = mobs[i];
                if (!Bukkit.isOwnedByCurrentRegion(mob) || !mob.isValid() || mob.isDead()
                        || !mob.hasAI() || !mob.isAware() || mob.getRemoveWhenFarAway() || !mob.isMarkedInvulnerable()) continue;
                var pos = mob.getLocation();
                if (pos.getX() < x + 6 || pos.getX() >= x + 14 || pos.getZ() < z + 6 || pos.getZ() >= z + 14
                        || pos.getY() < 200 || pos.getY() >= 203) continue;
                valid++;
                if (data.hasEntityTickingEntity(((org.bukkit.craftbukkit.entity.CraftEntity) mob).getHandle())) ticking++;
                int age = mob.getTicksLived();
                if (age > ages[i]) advanced++;
                ages[i] = age;
            }
            Bukkit.getLogger().info("FIXED_MOBS " + sample + " " + hub + " " + valid + " " + ticking + " " + advanced);
        }
    }
    private final Pen[] pens = new Pen[20];

    private static final class Farm {
        org.bukkit.entity.Sheep sheep;
        void check(org.bukkit.World world, int x, int z, int sample, int distance) {
            if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                Bukkit.getLogger().info("UNLOADED " + distance + " " + sample);
                return;
            }
            var lamp = world.getBlockAt(x, 202, z);
            var source = lamp.getRelative(BlockFace.WEST);
            var chest = world.getBlockAt(x + 3, 202, z);
            var hopper = chest.getRelative(BlockFace.UP);
            if (sheep == null) {
                lamp.setType(Material.REDSTONE_LAMP);
                chest.setType(Material.CHEST);
                hopper.setType(Material.HOPPER);
                ((org.bukkit.block.Hopper) hopper.getState()).getInventory().setItem(0, new ItemStack(Material.STONE, 64));
                for (int i = 0; i < 4; i++) for (int j = 0; j < 4; j++) {
                    var crop = world.getBlockAt(x + i, 202, z + 4 + j);
                    crop.getRelative(BlockFace.DOWN).setType(Material.FARMLAND);
                    crop.setType(Material.WHEAT);
                    world.getBlockAt(x + i, 204, z + 4 + j).setType(Material.GLOWSTONE);
                }
                var pen = world.getBlockAt(x + 6, 202, z);
                pen.getRelative(BlockFace.DOWN).setType(Material.STONE);
                for (var face : new BlockFace[]{BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
                    pen.getRelative(face).setType(Material.GLASS);
                    pen.getRelative(face).getRelative(BlockFace.UP).setType(Material.GLASS);
                }
                sheep = world.spawn(pen.getLocation().add(.5, 0, .5), org.bukkit.entity.Sheep.class);
                sheep.setRemoveWhenFarAway(false);
            }
            int growth = 0, plants = 0;
            for (int i = 0; i < 4; i++) for (int j = 0; j < 4; j++) {
                if (world.getBlockAt(x+i, 202, z+4+j).getBlockData() instanceof org.bukkit.block.data.Ageable crop) {
                    growth += crop.getAge();
                    plants++;
                }
            }
            int transferred = 0;
            for (var item : ((org.bukkit.block.Chest) chest.getState()).getBlockInventory().getContents())
                if (item != null && item.getType() == Material.STONE) transferred += item.getAmount();
            boolean lit = ((org.bukkit.block.data.Lightable)lamp.getBlockData()).isLit();
            int ticks = Bukkit.isOwnedByCurrentRegion(sheep) && sheep.isValid() ? sheep.getTicksLived() : -1;
            Bukkit.getLogger().info("FARM " + distance + " " + sample + " " + ticks + " " + plants + " " + growth
                + " " + transferred + " " + (lit ? 1 : 0));
            source.setType(sample % 2 == 1 ? Material.REDSTONE_BLOCK : Material.AIR);
        }
    }
    private final Farm[] farms = {new Farm(), new Farm()};
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof ConsoleCommandSender)) return false;
        if (args.length > 0) {
            if (args.length != 6 || !args[0].equals("hopper")) return false;
            int x = Integer.parseInt(args[1]), y = Integer.parseInt(args[2]), z = Integer.parseInt(args[3]);
            var world = Bukkit.getWorlds().getFirst();
            Bukkit.getRegionScheduler().execute(this, world, x >> 4, z >> 4, () -> {
                if (!Bukkit.isOwnedByCurrentRegion(world, (x - 1) >> 4, z >> 4)) return;
                var chest = world.getBlockAt(x, y, z);
                var block = world.getBlockAt(x - 1, y, z);
                if (chest.getType() != Material.CHEST) chest.setType(Material.CHEST);
                Hopper hopper = (Hopper) Material.HOPPER.createBlockData();
                hopper.setFacing(BlockFace.EAST);
                if (!block.getBlockData().equals(hopper)) block.setBlockData(hopper);
                var inventory = ((org.bukkit.block.Hopper) block.getState()).getInventory();
                inventory.setItem(0, new ItemStack(Material.STONE, 16));
                var item = inventory.getItem(0);
                if (chest.getType() == Material.CHEST && item != null && item.getType() == Material.STONE
                        && item.getAmount() == 16) getLogger().info("HOPPER_OK " + args[4] + " " + args[5]);
            });
            return true;
        }
        long now = System.nanoTime();
        sample("global", RegionizedServer.getGlobalTickData(), now);
        sample("busy", blast.region.RegionStats.current(), now);
        int stride = Integer.getInteger("blast.bench.stride", 0);
        int sample = ++samples;
        if (Boolean.getBoolean("blast.bench.traceHubs")) {
            var world = Bukkit.getWorlds().getFirst();
            boolean topology = Boolean.getBoolean("blast.bench.topology");
            if (topology) workers(sample);
            if (Boolean.getBoolean("blast.bench.traceAutosave")) {
                var level = ((org.bukkit.craftbukkit.CraftWorld)world).getHandle();
                getLogger().info("SAVES " + sample + " " + Boolean.getBoolean("blast.region.paceAutosave")
                        + " " + (ROUTE_OFFSET == 1) + " " + blast.BlastConfig.regionThreading
                        + " " + level.paperConfig().chunks.autoSaveInterval.value()
                        + " " + blast.region.AutosaveTrace.snapshot());
            }
            for (int i = 30; i < 90; i++) {
                int hub = i;
                int hubX = ROUTE_OFFSET + stride * (1 + hub % 10);
                int hubZ = ROUTE_OFFSET + stride * (1 + hub / 10);
                Bukkit.getRegionScheduler().execute(this, world, hubX, hubZ, () -> {
                    var region = io.papermc.paper.threadedregions.TickRegionScheduler.getCurrentRegion();
                    if (topology && ((sample % 12 == 0 && (hub == 80 || hub == 81))
                            || (sample % 6 == 0 && (hub == 30 || hub == 31)))) {
                        corridor(sample, hub, stride);
                    }
                    var data = region.getData().getWorldData();
                    if (FIXED_MOBS && hub >= 55 && hub < 75 && sample % 6 == 0) {
                        int x = 16 * hubX, z = 16 * hubZ;
                        int index = hub - 55;
                        if (sample == 6) {
                            pens[index] = new Pen();
                            pens[index].create(world, x, z);
                        } else {
                            pens[index].check(sample, hub, x, z, data);
                        }
                    }
                    if (CENSUS && hub == 80 && sample % 6 == 0) {
                        var level = ((org.bukkit.craftbukkit.CraftWorld) world).getHandle();
                        getLogger().info("DAYLIGHT " + sample + " " + level.getOverworldClockTime() + " " + level.isBrightOutside());
                        getLogger().info("OWNERSHIP " + sample + " " + region.regioniser.sectionChunkShift
                                + " " + Boolean.getBoolean("blast.region.splitGaps"));
                        census(sample, data);
                    }
                    var mspt = region.getData().getRegionSchedulingHandle().getMSPTData5s();
                    long p95 = -1;
                    if (mspt != null && mspt.rawData().length > 0) {
                        long[] ticks = mspt.rawData().clone();
                        Arrays.sort(ticks);
                        p95 = ticks[(int)Math.ceil(ticks.length * .95) - 1];
                    }
                    getLogger().info("HUB " + sample + " " + hub + " " + region.id + " "
                        + data.getEntityCount() + " " + data.getLocalPlayers().size() + " " + p95);
                });
            }
        }
        if (Boolean.getBoolean("blast.bench.plaza")) {
            var world = Bukkit.getWorlds().getFirst();
            Bukkit.getRegionScheduler().execute(this, world, 0, 0, () -> {
                int players = 0, zombies = 0;
                for (var entity : world.getNearbyEntities(new org.bukkit.Location(world, 0, 200, 0), 50, 16, 50)) {
                    if (entity instanceof org.bukkit.entity.Player) players++;
                    if (entity instanceof org.bukkit.entity.Zombie) zombies++;
                }
                getLogger().info("PLAZA " + sample + " " + players + " " + zombies);
            });
            return true;
        }
        if (Boolean.getBoolean("blast.bench.soak") && sample >= 5) {
            var world = Bukkit.getWorlds().getFirst();
            for (int i = 0; i < 2; i++) {
                int distance = i == 0 ? 1 : 4;
                int cx = ROUTE_OFFSET + stride + distance, cz = ROUTE_OFFSET + stride * 9;
                Farm farm = farms[i];
                Bukkit.getRegionScheduler().execute(this, world, cx, cz,
                    () -> farm.check(world, cx * 16 + 3, cz * 16 + 3, sample, distance));
            }
        }
        if (stride > 0) for (int i = 0; i < Integer.getInteger("blast.bench.travellers", 1); i++) {
            int index = i;
            var player = org.bukkit.Bukkit.getPlayerExact("Bot0" + i);
            if (player != null) {
                int row = Integer.getInteger("blast.bench.row");
                player.getScheduler().run(this, task -> {
                    var pos = player.getLocation();
                    var world = ((org.bukkit.craftbukkit.CraftWorld)pos.getWorld()).getHandle();
                    var left = world.regioniser.getRegionAtUnsynchronised(ROUTE_OFFSET + stride, ROUTE_OFFSET + row * stride);
                    var right = world.regioniser.getRegionAtUnsynchronised(ROUTE_OFFSET + 2 * stride, ROUTE_OFFSET + row * stride);
                    var current = io.papermc.paper.threadedregions.TickRegionScheduler.getCurrentRegion();
                    getLogger().info("CROSS " + java.time.Instant.now() + " x=" + pos.getBlockX()
                        + " z=" + pos.getBlockZ() + " region=" + (current == null ? -1 : current.id)
                        + " left=" + (left == null ? -1 : left.id) + " right=" + (right == null ? -1 : right.id)
                        + " traveller=" + index + " sample=" + sample);
                }, null);
            }
        }
        return true;
    }

    private void sample(String type, RegionScheduleHandle handle, long now) {
        var report = handle.getTickReport5s(now);
        var mspt = handle.getMSPTData5s();
        if (report == null || mspt == null || mspt.rawData().length == 0) return;
        long[] nanos = mspt.rawData().clone();
        Arrays.sort(nanos);
        getLogger().info(String.format(Locale.ROOT,
            "LOAD %s tps=%.3f p95=%.3f ticks=%d", type, report.tpsData().segmentAll().average(),
            nanos[(int) Math.ceil(.95 * nanos.length) - 1] / 1e6, nanos.length));
    }
}
