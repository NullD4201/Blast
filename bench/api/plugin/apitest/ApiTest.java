package apitest;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Bukkit;
import org.bukkit.GameRules;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

public final class ApiTest extends JavaPlugin {

    @Override
    public void onEnable() {
        // 자연 생성된 몹이 시험하는 몹의 길을 막거나 공격하지 않게 한다. server.properties 의 spawn-monsters 는 이제 쓰이지 않는다.
        Bukkit.getGlobalRegionScheduler().execute(this, () -> {
            for (final World world : Bukkit.getWorlds()) {
                world.setGameRule(GameRules.SPAWN_MOBS, false);
            }
        });
    }

    @Override
    public boolean onCommand(final CommandSender sender, final Command command, final String label, final String[] args) {
        if (command.getName().equals("apianswer")) {
            final CompletableFuture<String> question = Checks.QUESTIONS.remove(Integer.parseInt(args[0]));
            if (question != null) {
                question.complete(String.join(" ", List.of(args).subList(1, args.length)));
            }
            return true;
        }
        Checks.mode = args.length > 0 ? args[0] : "";
        Thread.ofPlatform().daemon().name("apitest").start(() -> {
            try {
                Checks.removeMobs(this);
            } catch (final Exception ex) {
                throw new IllegalStateException(ex);
            }
            for (final Checks checks : List.of(new NmsChecks(this), new ToolChecks(this), new ThreadChecks(this), new MoreChecks(this), new ViewChecks(this), new DamageChecks(this), new AiChecks(this), new CauseChecks(this), new EventChecks(this), new TeleportChecks(this), new PortalChecks(this), new PortalEventChecks(this), new FreezeChecks(this), new FunctionChecks(this), new ParityChecks(this), new SettingsChecks(this))) {
                if (checks instanceof SettingsChecks && !SettingsChecks.available()) continue;
                if (args.length > 1 && !checks.getClass().getSimpleName().equals(args[1])) continue;
                try {
                    checks.run();
                } catch (final Throwable thr) {
                    Checks.failed++;
                    this.getLogger().warning("APITEST FAIL " + checks.getClass().getSimpleName() + ": " + thr);
                    thr.printStackTrace();
                }
            }
            this.getLogger().info("APITEST DONE passed " + Checks.passed + ", failed " + Checks.failed);
        });
        return true;
    }
}
