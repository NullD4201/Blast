package blast.gate;

import net.minecraft.network.PacketListener;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;

/** Calls menus of plugins and mods inside the gate. */
public final class MenuGate {

    private MenuGate() {}

    /** Packets of a player who has a menu of a plugin or mod open usually reach that menu. */
    public static boolean beginPacket(final PacketListener listener) {
        return listener instanceof ServerGamePacketListenerImpl connection && connection.player != null
            && CompatGate.begin(connection.player.containerMenu.getClass());
    }

    public static void broadcastChanges(final AbstractContainerMenu menu) {
        final boolean gate = CompatGate.begin(menu.getClass());
        try {
            menu.broadcastChanges();
        } finally {
            CompatGate.end(gate);
        }
    }

    public static boolean stillValid(final AbstractContainerMenu menu, final Player player) {
        final boolean gate = CompatGate.begin(menu.getClass());
        try {
            return menu.stillValid(player);
        } finally {
            CompatGate.end(gate);
        }
    }

    public static void removed(final AbstractContainerMenu menu, final Player player) {
        final boolean gate = CompatGate.begin(menu.getClass());
        try {
            menu.removed(player);
        } finally {
            CompatGate.end(gate);
        }
    }
}
