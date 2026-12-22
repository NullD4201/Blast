package gatetest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.block.Blocks;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;

/**
 * region 을 모르는 플러그인처럼 다른 region 의 블록, 상자, 엔티티, scoreboard 를 바로 사용하고 결과가 깨지지 않았는지 확인한다.
 * 스레드에 안전하지 않은 자료 구조를 일부러 사용한다.
 */
public final class GateTest extends JavaPlugin implements Listener {

    static final int SITES = 12;
    static final int ITEMS_PER_CHEST = 27 * 32;

    final Map<String, Integer> plain = new HashMap<>(); // 동시에 접근하면 깨지는 맵
    long plainTotal;
    final AtomicReference<Thread> inside = new AtomicReference<>();
    final AtomicLong overlaps = new AtomicLong();
    final AtomicLong failures = new AtomicLong();
    final AtomicLong asyncCalls = new AtomicLong();
    final List<Location> sites = new ArrayList<>();
    final List<Zombie> mobs = new ArrayList<>();
    final Random random = new Random(1L);
    Objective objective;
    int worldNumber;
    volatile boolean running = true;
    volatile boolean waiting;
    final AtomicLong skipped = new AtomicLong();
    final AtomicLong switched = new AtomicLong();

    public static final class AskEvent extends Event implements Cancellable {
        static final HandlerList HANDLERS = new HandlerList();
        final int site;
        boolean cancelled;
        Material seen;

        AskEvent(final int site) {
            this.site = site;
        }

        @Override
        public HandlerList getHandlers() {
            return HANDLERS;
        }

        public static HandlerList getHandlerList() {
            return HANDLERS;
        }

        @Override
        public boolean isCancelled() {
            return this.cancelled;
        }

        @Override
        public void setCancelled(final boolean cancel) {
            this.cancelled = cancel;
        }
    }

    public static final class WaitEvent extends Event {
        static final HandlerList HANDLERS = new HandlerList();
        volatile boolean called;

        @Override
        public HandlerList getHandlers() {
            return HANDLERS;
        }

        public static HandlerList getHandlerList() {
            return HANDLERS;
        }
    }

    /** NMS 클래스를 상속한 몹. 다른 region 의 블록을 직접 읽고 쓴다. */
    final class SiteZombie extends Zombie {
        SiteZombie(final ServerLevel level) {
            super(EntityTypes.ZOMBIE, level);
        }

        @Override
        public void tick() {
            super.tick();
            if (this.tickCount % 10 == 0) {
                GateTest.this.guarded("mob", () -> {
                    final Location site = GateTest.this.sites.get(GateTest.this.random.nextInt(SITES));
                    final BlockPos pos = new BlockPos(site.getBlockX() - 1, 200, site.getBlockZ());
                    final Block bukkit = site.getWorld().getBlockAt(pos.getX(), pos.getY(), pos.getZ());
                    final var block = GateTest.this.random.nextBoolean() ? Blocks.GLASS : Blocks.STONE;
                    this.level().setBlock(pos, block.defaultBlockState(), 3);
                    if (this.level() == ((CraftWorld)site.getWorld()).getHandle()
                        && (!this.level().getBlockState(pos).is(block) || bukkit.getType().isAir())) {
                        throw new IllegalStateException("NMS block change was lost");
                    }
                });
            }
        }
    }

    interface Action {
        void run() throws Exception;
    }

    /** 직렬 플러그인의 코드가 동시에 실행되지 않았는지 함께 확인한다. */
    void guarded(final String name, final Action action) {
        final Thread self = Thread.currentThread();
        final Thread other = this.inside.get();
        if (other != null && other != self) {
            this.overlaps.incrementAndGet();
        }
        this.inside.set(self);
        try {
            this.plain.merge(name, 1, Integer::sum);
            ++this.plainTotal;
            action.run();
        } catch (final Throwable thr) {
            this.fail(name, thr);
        } finally {
            if (other != self) {
                this.inside.set(null);
            }
        }
    }

    void fail(final String name, final Throwable thr) {
        if (this.failures.incrementAndGet() <= 20) {
            this.getLogger().log(Level.SEVERE, "GATETEST failure in " + name, thr);
        }
    }

    void repeat(final String name, final long delay, final long period, final Action action) {
        Bukkit.getScheduler().runTaskTimer(this, () -> this.guarded(name, action), delay, period);
    }

    @Override
    public void onEnable() {
        final World world = Bukkit.getWorlds().get(0);
        this.guarded("setup", () -> {
            for (int i = 0; i < SITES; ++i) {
                final double angle = Math.PI * 2 * i / SITES;
                final Location site = new Location(world, Math.round(Math.cos(angle) * 6000), 200, Math.round(Math.sin(angle) * 6000));
                site.getChunk().addPluginChunkTicket(this);
                site.getBlock().setType(Material.CHEST);
                final Inventory inventory = ((Chest)site.getBlock().getState(false)).getInventory();
                for (int slot = 0; slot < 27; ++slot) {
                    inventory.setItem(slot, new ItemStack(Material.DIAMOND, 32));
                }
                this.sites.add(site);
            }
            final Scoreboard board = Bukkit.getScoreboardManager().getMainScoreboard();
            this.objective = board.getObjective("gatetest");
            if (this.objective == null) {
                this.objective = board.registerNewObjective("gatetest", Criteria.DUMMY, net.kyori.adventure.text.Component.text("gatetest"));
            }
            this.objective.getScore("total").setScore(0);
        });
        Bukkit.getPluginManager().registerEvents(this, this);

        this.repeat("transfer", 40L, 1L, this::transfer);
        this.repeat("teleport", 60L, 20L, this::moveMobs);
        this.repeat("players", 200L, 100L, this::movePlayers);
        this.repeat("world", 400L, 600L, this::cycleWorld);
        this.repeat("dimension", 300L, 40L, this::switchDimension);
        this.repeat("command", 100L, 40L, () -> {
            final int before = this.objective.getScore("total").getScore();
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "execute as @a at @s run scoreboard players add @s gatetest 1");
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "scoreboard players add total gatetest 1");
            if (this.objective.getScore("total").getScore() != before + 1) {
                throw new IllegalStateException("command did not run");
            }
        });

        // 다른 스레드가 호출한 이벤트를 기다린다. 게이트가 이 스레드를 기다리지 않아야 교착이 발생하지 않는다.
        Bukkit.getScheduler().runTaskTimer(this, () -> this.guarded("wait", () -> {
            final WaitEvent event = new WaitEvent();
            // 게이트는 어느 스레드를 기다리는지 알 수 없으므로, 이 동안에는 다른 비동기 이벤트도 월드를 사용하지 못할 수 있다
            this.waiting = true;
            java.util.concurrent.CompletableFuture.runAsync(() -> Bukkit.getPluginManager().callEvent(event)).join();
            if (!event.called) {
                throw new IllegalStateException("listener was not called");
            }
            Bukkit.getScheduler().runTaskLater(this, () -> this.waiting = false, 20L);
        }), 700L, 6000L);

        for (int i = 0; i < 2; ++i) {
            final Thread thread = new Thread(this::callEvents, "GateTest async " + i);
            thread.setDaemon(true);
            thread.start();
        }
    }

    @Override
    public void onDisable() {
        this.running = false;
        this.report(Bukkit.getConsoleSender());
    }

    Inventory chest(final int site) {
        return ((Chest)this.sites.get(site).getBlock().getState(false)).getInventory();
    }

    /** 두 region 의 상자 사이에서 아이템을 옮긴다. 전체 개수는 변하지 않아야 한다. */
    void transfer() {
        final Inventory from = this.chest(this.random.nextInt(SITES));
        final Inventory to = this.chest(this.random.nextInt(SITES));
        final int wanted = 1 + this.random.nextInt(8);
        final int missing = from.removeItem(new ItemStack(Material.DIAMOND, wanted)).values().stream().mapToInt(ItemStack::getAmount).sum();
        if (wanted > missing) {
            for (final ItemStack rest : to.addItem(new ItemStack(Material.DIAMOND, wanted - missing)).values()) {
                from.addItem(rest);
            }
        }
    }

    void moveMobs() {
        final World world = this.sites.get(0).getWorld();
        this.mobs.removeIf(mob -> !mob.isAlive()); // 햇빛에 타서 죽은 몹은 텔레포트할 수 없다
        while (this.mobs.size() < SITES) {
            final Location site = this.sites.get(this.mobs.size()).clone().add(0.5, 2, 0.5);
            final SiteZombie mob = new SiteZombie(((CraftWorld)world).getHandle());
            mob.setPos(site.getX(), site.getY(), site.getZ());
            mob.setPersistenceRequired();
            mob.setNoAi(true);
            ((CraftWorld)world).getHandle().addFreshEntity(mob);
            this.mobs.add(mob);
        }
        final Entity mob = this.mobs.get(this.random.nextInt(this.mobs.size())).getBukkitEntity();
        this.teleport(mob, this.sites.get(this.random.nextInt(SITES)).clone().add(0.5, 2, 0.5));
    }

    void teleport(final Entity entity, final Location to) {
        if (!entity.teleport(to)) {
            throw new IllegalStateException("teleport failed");
        }
        final Location now = entity.getLocation();
        if (now.getWorld() != to.getWorld() || now.distanceSquared(to) > 4) {
            throw new IllegalStateException("entity is at " + now + " and not at " + to);
        }
    }

    void movePlayers() {
        final List<Player> players = new ArrayList<>(Bukkit.getOnlinePlayers());
        if (players.size() < 2) {
            return;
        }
        final Player player = players.get(this.random.nextInt(players.size()));
        final Player other = players.get(this.random.nextInt(players.size()));
        if (player != other && !player.isDead() && !other.isDead() && player.isValid() && other.isValid()) {
            this.teleport(player, other.getLocation());
        }
    }

    /** 틱 도중에 게이트를 기다리는 플레이어를 다른 월드로 옮긴다. 플레이어의 나머지 틱은 새 월드에서 실행되어야 한다. */
    void switchDimension() throws InterruptedException {
        final List<Player> players = new ArrayList<>(Bukkit.getOnlinePlayers());
        java.util.Collections.shuffle(players, this.random);
        Thread.sleep(150L); // 그동안 다른 region 이 플레이어의 틱에서 게이트를 기다린다
        for (final Player player : players.subList(0, Math.min(6, players.size()))) {
            if (!player.isDead() && player.isValid()) {
                final boolean back = player.getWorld().getEnvironment() == World.Environment.NETHER;
                this.teleport(player, new Location(Bukkit.getWorlds().get(back ? 0 : 1), 400.5 * this.random.nextInt(8), 200, 0.5));
                this.switched.incrementAndGet();
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onKick(final org.bukkit.event.player.PlayerKickEvent event) {
        this.fail("kick", new IllegalStateException(event.getPlayer().getName() + " was kicked: " + event.getCause()));
    }

    void cycleWorld() {
        final String name = "gatetest_" + this.worldNumber++ % 2;
        final World world = Bukkit.createWorld(new WorldCreator(name).generateStructures(false));
        final Block block = world.getBlockAt(100, 100, 100);
        block.setType(Material.GOLD_BLOCK);
        if (block.getType() != Material.GOLD_BLOCK) {
            throw new IllegalStateException("block change was lost");
        }
        this.mobs.removeIf(mob -> !mob.isAlive());
        if (!this.mobs.isEmpty()) {
            // 다른 월드로 이동하면 NMS 엔티티가 새로 만들어진다
            final Entity mob = this.mobs.remove(0).getBukkitEntity();
            final Location back = mob.getLocation();
            this.teleport(mob, new Location(world, 100.5, 102, 100.5));
            final Entity moved = Bukkit.getEntity(mob.getUniqueId());
            if (moved == null) {
                throw new IllegalStateException("entity was lost");
            }
            this.teleport(moved, back);
            final Entity returned = Bukkit.getEntity(mob.getUniqueId());
            if (((CraftEntity)returned).getHandle() instanceof SiteZombie zombie) {
                this.mobs.add(zombie);
            } else {
                returned.remove();
            }
        }
        if (!Bukkit.unloadWorld(world, true) || Bukkit.getWorld(name) != null) {
            throw new IllegalStateException("world was not unloaded");
        }
    }

    /** 다른 스레드에서 동기 이벤트를 호출하고 바로 결과를 읽는다. */
    void callEvents() {
        final Random random = new Random();
        while (this.running) {
            try {
                Thread.sleep(50L);
                final AskEvent event = new AskEvent(random.nextInt(SITES));
                Bukkit.getPluginManager().callEvent(event);
                if (this.running && (!event.isCancelled() || event.seen != Material.CHEST)) {
                    throw new IllegalStateException("async event returned " + event.seen);
                }
                this.asyncCalls.incrementAndGet();
            } catch (final InterruptedException ex) {
                return;
            } catch (final Throwable thr) {
                if (this.running) {
                    this.fail("async event", thr);
                }
            }
        }
    }

    @EventHandler
    public void onAsk(final AskEvent event) {
        if (this.waiting && !Bukkit.isPrimaryThread()) {
            this.skipped.incrementAndGet();
            event.setCancelled(true);
            event.seen = Material.CHEST;
            return;
        }
        this.guarded("async event", () -> {
            if (!Bukkit.isPrimaryThread()) {
                throw new IllegalStateException("not on the primary thread");
            }
            event.seen = this.sites.get(event.site).getBlock().getType();
            event.setCancelled(true);
        });
    }

    @EventHandler
    public void onWait(final WaitEvent event) {
        event.called = true;
    }

    @EventHandler
    public void onMove(final PlayerMoveEvent event) {
        this.guarded("move", () -> {
            if (this.random.nextInt(20) == 0) {
                final Location site = this.sites.get(this.random.nextInt(SITES));
                final Block block = site.getWorld().getBlockAt(site.getBlockX() + 1, 200, site.getBlockZ());
                final Material type = this.random.nextBoolean() ? Material.STONE : Material.DIRT;
                block.setType(type);
                if (block.getType() != type) {
                    throw new IllegalStateException("block change was lost");
                }
            }
        });
    }

    @EventHandler
    public void onDamage(final EntityDamageEvent event) {
        this.guarded("damage", () -> event.getEntity().getNearbyEntities(4, 4, 4));
    }

    void report(final CommandSender sender) {
        this.guarded("report", () -> {
            int items = 0;
            for (int i = 0; i < SITES; ++i) {
                for (final ItemStack item : this.chest(i).getContents()) {
                    items += item == null ? 0 : item.getAmount();
                }
            }
            final int expected = SITES * ITEMS_PER_CHEST;
            final long sum = this.plain.values().stream().mapToLong(Integer::longValue).sum();
            final boolean ok = items == expected && sum == this.plainTotal && this.overlaps.get() == 0 && this.failures.get() == 0 && this.asyncCalls.get() > 0;
            sender.sendMessage("GATETEST plugin " + (ok ? "OK" : "FAILED") + " items=" + items + "/" + expected + " calls=" + sum + "/" + this.plainTotal
                + " overlaps=" + this.overlaps + " failures=" + this.failures + " async=" + this.asyncCalls + " skipped=" + this.skipped + " switched=" + this.switched
                + " scoreboard=" + this.objective.getScore("total").getScore() + " " + this.plain);
        });
    }

    @Override
    public boolean onCommand(final CommandSender sender, final Command command, final String label, final String[] args) {
        this.report(sender);
        return true;
    }
}
