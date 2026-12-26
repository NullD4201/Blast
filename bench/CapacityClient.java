import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import net.minecraft.SharedConstants;
import net.minecraft.network.protocol.configuration.ConfigurationProtocols;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.login.LoginProtocols;
import net.minecraft.server.Bootstrap;

/** Exercise the entire login/configuration path using only loopback sockets. */
public class CapacityClient {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void await(BlastBench.Bot bot, boolean accept) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(40);
        while (!bot.inPlay && !bot.closed && System.nanoTime() < end) Thread.sleep(10);
        if (accept) {
            check(bot.inPlay && !bot.closed, "expected admission: " + bot.name + " " + bot.closeReason);
        } else {
            check(bot.closed && !bot.inPlay && bot.closeReason.contains("multiplayer.disconnect.server_full"),
                "expected server_full: " + bot.name + " " + bot.closeReason);
        }
    }

    private static BlastBench.Bot connect(int index, int port) {
        var bot = new BlastBench.Bot(index, port, new CountDownLatch(1));
        Thread.ofVirtual().start(bot);
        return bot;
    }

    private static void disconnect(List<BlastBench.Bot> bots) throws Exception {
        BlastBench.stopBots(bots);
        for (var bot : bots) check(bot.closed && bot.drained, "unclean exit: " + bot.name);
    }

    // Hold the last reservation before acknowledging login, then drop the socket.
    private static final class Pending extends BlastBench.Bot {
        final CountDownLatch reserved = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

        Pending(int index, int port) {
            super(index, port, new CountDownLatch(1));
        }

        @Override
        void send(int id, java.util.function.Consumer<net.minecraft.network.FriendlyByteBuf> writer)
                throws java.io.IOException {
            if (id == BlastBench.LOGIN_OUT.get("login_acknowledged")) {
                reserved.countDown();
                try {
                    release.await(15, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
                close();
                throw new java.io.IOException("intentional login interruption");
            }
            super.send(id, writer);
        }
    }
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        BlastBench.ids(LoginProtocols.CLIENTBOUND_TEMPLATE, BlastBench.LOGIN_IN);
        BlastBench.ids(LoginProtocols.SERVERBOUND_TEMPLATE, BlastBench.LOGIN_OUT);
        BlastBench.ids(ConfigurationProtocols.CLIENTBOUND_TEMPLATE, BlastBench.CONFIG_IN);
        BlastBench.ids(ConfigurationProtocols.SERVERBOUND_TEMPLATE, BlastBench.CONFIG_OUT);
        BlastBench.ids(GameProtocols.CLIENTBOUND_TEMPLATE, BlastBench.PLAY_IN);
        BlastBench.ids(GameProtocols.SERVERBOUND_TEMPLATE, BlastBench.PLAY_OUT);
        int port = Integer.parseInt(args[0]);
        int limit = Integer.parseInt(args[1]);
        check(limit == 2 || limit == 20, "expected limit 2 or 20");
        var active = new java.util.ArrayList<BlastBench.Bot>();
        try {
            for (int i = 0; i < limit; i++) active.add(connect(i, port));
            for (var bot : active) await(bot, true);
            System.out.println("CAPACITY filled=" + limit);
            for (int round = 0; round < 3; round++) {
                await(connect(limit, port), false);
                for (var bot : active) check(!bot.closed, "incumbent disconnected: " + bot.name);
                var leaving = active.removeFirst();
                disconnect(List.of(leaving));
                Thread.sleep(500);
                var pending = new Pending(leaving.index, port);
                Thread.ofVirtual().start(pending);
                try {
                    check(pending.reserved.await(10, TimeUnit.SECONDS), "missing reservation " + pending.closeReason);
                    await(connect(limit, port), false);
                } finally {
                    pending.release.countDown();
                }
                for (int i = 0; i < 500 && !pending.closed; i++) Thread.sleep(10);
                check(pending.closed && !pending.inPlay, "interruption failed");
                Thread.sleep(500);
                var returning = connect(leaving.index, port);
                active.add(returning);
                await(returning, true);
                System.out.println("CAPACITY round=" + round + " full=denied pending=denied rejoined=" + returning.name);
            }
            for (var bot : active) check(!bot.closed, "incumbent lost: " + bot.name);
            disconnect(active);
            active.clear();
            Thread.sleep(500);
            var replacement = connect(limit, port);
            active.add(replacement);
            await(replacement, true);
            disconnect(active);
            active.clear();
            System.out.println("CAPACITY PASS " + limit);
        } finally {
            BlastBench.stopBots(active);
        }
    }
}
