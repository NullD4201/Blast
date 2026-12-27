package shots;

import com.moulberry.axiom.packets.AxiomServerboundSetBlock;
import java.util.Map;
import java.util.UUID;
import kr.mcv.nulld.neophone.mod.call.CallPayloads;
import kr.mcv.nulld.neophone.mod.client.call.CallClient;
import kr.mcv.nulld.neophone.mod.client.screen.PhoneScreen;
import kr.mcv.nulld.neophone.mod.network.PhonePayloads.PhoneAction;
import live.neocity.entity.AutomobileEntity;
import live.neocity.entity.DriveSystemsInput;
import live.neocity.entity.HitboxEntity;
import live.neocity.neoforge.DrivingControls;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

public final class ProjectActions {
    private static UUID device;

    public static void act(String command) {
        var mc = Minecraft.getInstance();
        var p = mc.player;
        var hand = InteractionHand.MAIN_HAND;
        String[] args = command.split(" ");
        switch (args[0]) {
            case "dismiss" -> {
                var screen = mc.gui.screen();
                if (screen != null && screen.getClass().getSimpleName().equals("AxiomIntroductionScreen"))
                    screen.onClose();
            }
            case "open" -> mc.gameMode.useItem(p, hand);
            case "activate" -> {
                var screen = (PhoneScreen) mc.gui.screen();
                screen.context().send(new PhoneAction(screen.device(), PhoneAction.Kind.ACTIVATE, false));
            }
            case "device" -> {
                var screen = (PhoneScreen) mc.gui.screen();
                device = screen.device();
                System.out.println("PHONE_NUMBER " + screen.context().number().replaceAll("[^0-9]", ""));
            }
            case "text" -> ClientPacketDistributor.sendToServer(
                new CallPayloads.SendText(device, args[1], "text", args[2], "", 133L));
            case "dial" -> ClientPacketDistributor.sendToServer(new CallPayloads.Dial(device, args[1]));
            case "ANSWER", "HANG_UP" -> ClientPacketDistributor.sendToServer(new CallPayloads.CallAction(
                device, CallClient.lastCallUpdate().callId(), CallPayloads.CallAction.Kind.valueOf(args[0]), true));
            case "state" -> {
                var call = CallClient.lastCallUpdate();
                var received = CallClient.lastTextArrived();
                var result = CallClient.lastTextResult();
                System.out.println("PHONE " + (call == null ? "-" : call.callId() + " " + call.state() + " " + call.voice())
                    + " incoming=" + (received == null ? "-" : received.preview())
                    + " result=" + (result == null ? "-" : result.status()));
            }
            case "thread" -> {
                CallClient.openThreadNext(device, args[1]);
                ((PhoneScreen) mc.gui.screen()).context().open("messages");
            }
            case "read" -> System.out.println("THREAD " + String.valueOf(CallClient.data(
                device, CallPayloads.View.THREAD, args[1])).contains(args[2]));
            case "close" -> ((PhoneScreen) mc.gui.screen()).requestClose();
            case "edit" -> {
                var pos = new BlockPos(634, 201, 640);
                var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
                new AxiomServerboundSetBlock(Map.of(pos, Blocks.LAPIS_BLOCK.defaultBlockState()),
                    true, AxiomServerboundSetBlock.REASON_REPLACEMODE, false, hit, hand, 0).send();
            }
            case "block" -> System.out.println("EDIT " + mc.level.getBlockState(new BlockPos(634, 201, 640)));
            case "mount" -> {
                var box = mc.level.getEntitiesOfClass(HitboxEntity.class, p.getBoundingBox().inflate(7))
                    .stream().min(java.util.Comparator.comparingDouble(b -> b.distanceToSqr(p))).orElseThrow();
                var hit = new net.minecraft.world.phys.EntityHitResult(box, box.getBoundingBox().getCenter());
                System.out.println("MOUNT " + mc.gameMode.interact(p, box, hit, hand));
            }
            case "start" -> ClientPacketDistributor.sendToServer(new DriveSystemsInput(
                (AutomobileEntity) p.getVehicle(), DriveSystemsInput.IGNITION, 0));
            case "go", "stop" -> DrivingControls.ACCELERATE.setDown(args[0].equals("go"));
            case "car" -> {
                if (p.getVehicle() instanceof AutomobileEntity car) {
                    System.out.println("CAR " + car.getId() + " " + car.getPassengers().size()
                        + " " + car.getZ() + " " + car.engineRunning() + " " + car.getHSpeed());
                } else System.out.println("CAR absent");
            }
            default -> throw new IllegalArgumentException(command);
        }
    }
}
