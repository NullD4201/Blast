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
        var joined = new CountDownLatch(1);
        var bot = new BlastBench.Bot(0, Integer.parseInt(args[0]), joined);
        Thread.ofVirtual().start(bot);
        try {
            if (!joined.await(30, TimeUnit.SECONDS)) throw new IllegalStateException("Join timed out");
            Thread.sleep(3000);
        } finally {
            BlastBench.stopBots(List.of(bot));
        }
    }
}
