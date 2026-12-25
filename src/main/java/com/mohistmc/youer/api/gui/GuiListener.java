package com.mohistmc.youer.api.gui;

import java.util.HashMap;
import java.util.Map;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;

public class GuiListener {

    public static Map<Player, GUI> openGUI = new java.util.concurrent.ConcurrentHashMap<>(); // Blast - region threading

    public static void onInventoryClickEvent(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player p)) {
            return;
        }
        if (event.getCurrentItem() == null) {
            return;
        }
        if (openGUI.containsKey(p)) {
            GUI gui = openGUI.get(p);
            event.setCancelled(true);
            if (event.getInventory() == gui.inv) {
                int index = event.getRawSlot();
                if (index < gui.items.length) {
                    if (gui.items[index] != null) {
                        // Blast start - compatibility gate, the action may use other regions
                        blast.gate.CompatGate.run(blast.gate.GateOwners.BUILT_IN, () -> gui.items[index].ClickAction(event.getClick(), p, gui.items[index].display));
                        // Blast end - compatibility gate
                    }
                }
            }
        }
    }

    public static void onInventoryCloseEvent(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player p)) {
            return;
        }
        if (openGUI.containsKey(p)) {
            GUI gui = openGUI.get(p);
            if (event.getInventory() == gui.inv) {
                openGUI.remove((Player) event.getPlayer());
            }
        }
    }
}
