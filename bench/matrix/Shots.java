package shots;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = "shots", dist = Dist.CLIENT)
public final class Shots {
    private long start = System.nanoTime();
    private int ticks;
    public Shots() {
        NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, event -> {
            var mc = Minecraft.getInstance();
            if (System.nanoTime() - start > 210_000_000_000L) mc.stop();
            if (new java.io.File("close.signal").exists()) mc.stop();
            if (mc.player == null || mc.level == null) return;
            if (++ticks == 40) System.out.println("MATRIX READY " + mc.player.getName().getString());
            var signal = java.nio.file.Path.of("cmd.signal");
            if (java.nio.file.Files.exists(signal)) {
                try {
                    String cmd = java.nio.file.Files.readString(signal);
                    java.nio.file.Files.delete(signal);
                    if (cmd.startsWith("project ")) {
                        try {
                            Class.forName("shots.ProjectActions").getMethod("act", String.class)
                                .invoke(null, cmd.substring(8));
                        } catch (ReflectiveOperationException | LinkageError e) {
                            System.out.println("PROJECT ERROR");
                            e.printStackTrace();
                        }
                    } else if (cmd.equals("openBag")) {
                        mc.player.getInventory().setSelectedSlot(2);
                        mc.gameMode.useItem(mc.player, net.minecraft.world.InteractionHand.MAIN_HAND);
                    } else if (cmd.equals("closeMenu")) {
                        mc.player.closeContainer();
                    } else if (cmd.equals("menuState") || cmd.equals("swapFirst")) {
                        var menu = mc.player.containerMenu;
                        System.out.println("MENU " + menu.getClass().getName() + " first=" + menu.getSlot(0).getItem()
                            + " hotbar=" + mc.player.getInventory().getItem(0));
                        if (cmd.equals("swapFirst") && menu.containerId != 0
                                && menu.getClass().getName().contains("sophisticated")) {
                            mc.gameMode.handleContainerInput(menu.containerId, 0, 0,
                                net.minecraft.world.inventory.ContainerInput.SWAP, mc.player);
                        }
                    } else if (cmd.startsWith("break ") || cmd.startsWith("place ")) {
                        String[] parts = cmd.split(" ");
                        var pos = new net.minecraft.core.BlockPos(Integer.parseInt(parts[1]), 201, Integer.parseInt(parts[2]));
                        var up = net.minecraft.core.Direction.UP;
                        if (cmd.startsWith("break ")) {
                            // Axiom reads the current pick even for an explicitly targeted break.
                            var previous = mc.hitResult;
                            try {
                                mc.hitResult = new net.minecraft.world.phys.BlockHitResult(
                                    net.minecraft.world.phys.Vec3.atCenterOf(pos).add(0, 0.5, 0), up, pos, false);
                                mc.gameMode.startDestroyBlock(pos, up);
                            } finally {
                                mc.hitResult = previous;
                            }
                        } else {
                            var hit = new net.minecraft.world.phys.BlockHitResult(
                                net.minecraft.world.phys.Vec3.atCenterOf(pos).add(0, -0.5, 0), up, pos.below(), false);
                            var hand = parts.length == 4 && parts[3].equals("off")
                                ? net.minecraft.world.InteractionHand.OFF_HAND
                                : net.minecraft.world.InteractionHand.MAIN_HAND;
                            mc.gameMode.useItemOn(mc.player, hand, hit);
                        }
                    } else {
                        mc.player.connection.sendCommand(cmd);
                    }
                } catch (java.io.IOException ex) { throw new RuntimeException(ex); }
            }
        });
    }
}
