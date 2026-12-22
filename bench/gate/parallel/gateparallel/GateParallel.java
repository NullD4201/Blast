package gateparallel;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** region 지원을 선언했지만 다른 region 을 수정하는 플러그인. 수정할 때마다 예외가 발생해야 한다. */
public final class GateParallel extends JavaPlugin implements Listener {

    final AtomicLong rejected = new AtomicLong();
    final AtomicLong accepted = new AtomicLong();
    final AtomicLong gated = new AtomicLong();
    final AtomicLong digs = new AtomicLong();
    final AtomicLong failedDigs = new AtomicLong();
    final AtomicLong calls = new AtomicLong();
    final AtomicInteger running = new AtomicInteger();
    final AtomicInteger most = new AtomicInteger();

    @Override
    public void onEnable() {
        this.getServer().getPluginManager().registerEvents(this, this);
    }

    @EventHandler
    public void onMove(final PlayerMoveEvent event) {
        this.most.accumulateAndGet(this.running.incrementAndGet(), Math::max);
        try {
            if (this.calls.incrementAndGet() % 50L == 0L) {
                final Location far = event.getTo().clone().add(200_000, 0, 200_000);
                try {
                    far.getBlock().setType(Material.STONE);
                    // 게이트를 점유한 스레드에서 호출된 이벤트라면 region 도 점유하므로 안전하다
                    (blast.gate.CompatGate.isHeld() ? this.gated : this.accepted).incrementAndGet();
                } catch (final IllegalStateException ex) {
                    this.rejected.incrementAndGet();
                }
            }
            if (this.calls.get() % 200L == 0L) {
                this.dig(event.getPlayer());
            }
            for (int i = 0; i < 2000; ++i) {
                Thread.onSpinWait();
            }
        } finally {
            this.running.decrementAndGet();
        }
    }

    /** 블록을 캐던 플레이어가 먼 곳으로 이동한 뒤 새 블록을 캐기 시작하는 상황 */
    private void dig(final org.bukkit.entity.Player player) {
        final var handle = ((org.bukkit.craftbukkit.entity.CraftPlayer)player).getHandle();
        final var mode = handle.gameMode;
        try {
            final var destroying = mode.getClass().getDeclaredField("isDestroyingBlock");
            final var pos = mode.getClass().getDeclaredField("destroyPos");
            destroying.setAccessible(true);
            pos.setAccessible(true);
            destroying.setBoolean(mode, true);
            pos.set(mode, handle.blockPosition().offset(150_000, 0, 150_000));
            mode.handleBlockBreakAction(handle.blockPosition().above(), net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK,
                net.minecraft.core.Direction.UP, handle.level().getMaxY(), 0);
            destroying.setBoolean(mode, false);
            this.digs.incrementAndGet();
        } catch (final Exception ex) {
            if (this.failedDigs.incrementAndGet() <= 3L) {
                System.err.println("GATETEST failure in dig");
                ex.printStackTrace();
            }
        }
    }

    @Override
    public boolean onCommand(final CommandSender sender, final Command command, final String label, final String[] args) {
        sender.sendMessage("GATETEST parallel " + (this.accepted.get() == 0 && this.failedDigs.get() == 0 && this.digs.get() > 0 && this.rejected.get() > 0 && this.most.get() > 1 == blast.BlastConfig.regionThreading ? "OK" : "FAILED")
            + " calls=" + this.calls + " rejected=" + this.rejected + " accepted=" + this.accepted + " gated=" + this.gated + " digs=" + this.digs + " failed digs=" + this.failedDigs + " concurrent=" + this.most);
        return true;
    }
}
