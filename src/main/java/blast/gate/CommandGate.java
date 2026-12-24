package blast.gate;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.context.CommandContextBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.util.Set;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/** Decides which commands have to run inside the gate. */
public final class CommandGate {

    private static final GateOwner COMMANDS = new GateOwner(GateOwner.Kind.PLATFORM, "commands", "");

    /** Commands of Minecraft that work on several regions, or on state that all regions share. The others schedule their work. */
    private static final Set<String> SERIAL = Set.of(
        "bossbar", "clone", "compute", "data", "datapack", "dialog", "execute", "function", "item", "loot", "reload", "return",
        "save-all", "schedule", "scoreboard", "spectate", "spreadplayers", "tag", "team", "teammsg", "tm", "trigger", "waypoint"
    );

    static {
        COMMANDS.setParallel(false, "shared state");
    }

    private CommandGate() {}

    public static GateOwner owner(final ParseResults<?> parsed) {
        final CommandContextBuilder<?> context = parsed.getContext();
        if (!context.getNodes().isEmpty()) {
            final String name = context.getNodes().getFirst().getNode().getName();
            if (SERIAL.contains(name.startsWith("minecraft:") ? name.substring("minecraft:".length()) : name)) {
                return COMMANDS;
            }
        }
        final Command<?> command = context.getLastChild().getCommand();
        return command == null ? GateOwner.PLATFORM : GateOwners.of(command.getClass());
    }

    public static void run(final BasicCommand command, final CommandSourceStack source, final String[] args) throws CommandSyntaxException {
        final GateOwner owner = GateOwners.of(command.getClass());
        if (owner.parallel()) {
            command.execute(source, args);
            return;
        }
        CompatGate.enter(owner);
        try {
            command.execute(source, args);
        } finally {
            CompatGate.exit();
        }
    }

    /** Runs the functions of data packs that are tagged with {@code minecraft:tick} or {@code minecraft:load}. Called once per global tick. */
    public static void tickFunctions(final MinecraftServer server) {
        if (server.getFunctions().hasWork()) {
            CompatGate.run(COMMANDS, () -> server.getFunctions().tick());
        }
    }

    /** Runs the functions that were scheduled with {@code /schedule}. */
    public static void tickScheduledFunctions(final ServerLevel world) {
        if (world.scheduledEvents.hasEvents()) {
            CompatGate.run(COMMANDS, () -> world.scheduledEvents.tick(world.getServer(), world.serverLevelData.getGameTime()));
        }
    }
}
