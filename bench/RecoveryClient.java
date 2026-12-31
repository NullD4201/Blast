import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import net.minecraft.SharedConstants;
import net.minecraft.network.protocol.configuration.ConfigurationProtocols;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.login.LoginProtocols;
import net.minecraft.server.Bootstrap;

public class RecoveryClient {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        BlastBench.ids(LoginProtocols.CLIENTBOUND_TEMPLATE, BlastBench.LOGIN_IN);
        BlastBench.ids(LoginProtocols.SERVERBOUND_TEMPLATE, BlastBench.LOGIN_OUT);
        BlastBench.ids(ConfigurationProtocols.CLIENTBOUND_TEMPLATE, BlastBench.CONFIG_IN);
        BlastBench.ids(ConfigurationProtocols.SERVERBOUND_TEMPLATE, BlastBench.CONFIG_OUT);
        BlastBench.ids(GameProtocols.CLIENTBOUND_TEMPLATE, BlastBench.PLAY_IN);
        BlastBench.ids(GameProtocols.SERVERBOUND_TEMPLATE, BlastBench.PLAY_OUT);
        if (args.length == 2 && args[1].equals("handoff")) {
            for (int delay : new int[]{0, 25, 45, 55, 70, 90}) {
                var cut = new CountDownLatch(1);
                var attempt = new BlastBench.Bot(0, Integer.parseInt(args[0]), new CountDownLatch(1)) {
                    @Override boolean enterPlay() throws InterruptedException {
                        Thread.sleep(delay);
                        cut.countDown();
                        return false; // connect() closes the socket in finally
                    }
                };
                var thread = Thread.ofVirtual().start(attempt);
                thread.join(30000);
                if (thread.isAlive() || cut.getCount() != 0)
                    throw new IllegalStateException("Configuration failed: " + attempt.closeReason);
                Thread.sleep(1000);
                join(args[0], 500);
                System.out.println("Rejoined after " + delay + " ms cut");
                Thread.sleep(1000);
            }
            return;
        }
        join(args[0], args.length == 2 && args[1].equals("pressure") ? 8000 : 3000);
    }

    private static void join(String port, int duration) throws Exception {
        var joined = new CountDownLatch(1);
        var bot = new BlastBench.Bot(0, Integer.parseInt(port), joined);
        Thread.ofVirtual().start(bot);
        try {
            if (!joined.await(30, TimeUnit.SECONDS)) throw new IllegalStateException("Join timed out");
            Thread.sleep(duration);
            if (bot.closed) throw new IllegalStateException(bot.closeReason);
        } finally {
            BlastBench.stopBots(List.of(bot));
        }
    }
}
