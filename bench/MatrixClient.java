import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import net.minecraft.SharedConstants;
import net.minecraft.network.protocol.configuration.ConfigurationProtocols;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.login.LoginProtocols;
import net.minecraft.server.Bootstrap;

public class MatrixClient {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        BlastBench.ids(LoginProtocols.CLIENTBOUND_TEMPLATE, BlastBench.LOGIN_IN);
        BlastBench.ids(LoginProtocols.SERVERBOUND_TEMPLATE, BlastBench.LOGIN_OUT);
        BlastBench.ids(ConfigurationProtocols.CLIENTBOUND_TEMPLATE, BlastBench.CONFIG_IN);
        BlastBench.ids(ConfigurationProtocols.SERVERBOUND_TEMPLATE, BlastBench.CONFIG_OUT);
        BlastBench.ids(GameProtocols.CLIENTBOUND_TEMPLATE, BlastBench.PLAY_IN);
        BlastBench.ids(GameProtocols.SERVERBOUND_TEMPLATE, BlastBench.PLAY_OUT);
        var joined = new CountDownLatch(2);
        int port = Integer.parseInt(args[0]);
        var bots = List.of(new BlastBench.Bot(0, port, joined), new BlastBench.Bot(1, port, joined));
        for (var bot : bots) Thread.ofVirtual().start(bot);
        try {
            if (!joined.await(25, TimeUnit.SECONDS)) {
                for (var bot : bots) System.out.println(bot.name + " " + bot.closeReason);
                throw new IllegalStateException("Join timed out");
            }
            System.out.println("JOINED");
            var input = new java.io.BufferedReader(new java.io.InputStreamReader(System.in));
            for (String line; (line = input.readLine()) != null;) {
                var bot = bots.get(Integer.parseInt(line.substring(0, 1)));
                String command = line.substring(2);
                bot.send(BlastBench.PLAY_OUT.get("chat_command"), b -> b.writeUtf(command));
            }
        } finally {
            BlastBench.stopBots(bots);
        }
    }
}
