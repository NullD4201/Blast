package probe;

import appeng.api.config.Actionable;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.networking.crafting.CalculationStrategy;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.crafting.ICraftingSimulationRequester;
import appeng.api.networking.IGridNode;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.blockentity.crafting.PatternProviderBlockEntity;
import appeng.blockentity.storage.DriveBlockEntity;
import java.util.Arrays;
import java.util.concurrent.Future;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

@Mod("craftprobe")
public final class CraftProbe {
    private Future<ICraftingPlan> plan;

    public CraftProbe() {
        NeoForge.EVENT_BUS.addListener(RegisterCommandsEvent.class, event -> {
            var root = Commands.literal("craftprobe").requires(s -> s.getEntity() == null);
            for (String step : new String[]{"prepare", "seed", "plan", "submit", "read"}) {
                root.then(Commands.literal(step).executes(ctx -> {
                    try {
                        run(ctx.getSource().getServer().overworld(), step);
                        return 1;
                    } catch (Exception ex) {
                        ex.printStackTrace();
                        return 0;
                    }
                }));
            }
            event.getDispatcher().register(root);
        });
    }

    private void run(ServerLevel level, String step) throws Exception {
        var pos = new BlockPos(1023, 201, 645);
        var drive = (DriveBlockEntity) level.getBlockEntity(pos);
        var node = drive.getGridNode(Direction.UP);
        var grid = node.getGrid();
        var inv = grid.getStorageService().getInventory();
        var service = grid.getCraftingService();
        var source = IActionSource.empty();
        var input = AEItemKey.of(Items.EMERALD);
        var output = AEItemKey.of(Items.EMERALD_BLOCK);
        System.out.println("CRAFT " + step + " active=" + node.isActive());
        switch (step) {
            case "prepare" -> {
                var cell = BuiltInRegistries.ITEM.getValue(Identifier.parse("ae2:item_storage_cell_1k"));
                drive.getInternalInventory().setItemDirect(0, new ItemStack(cell));
                var provider = (PatternProviderBlockEntity) level.getBlockEntity(pos.east());
                ItemStack[] inputs = new ItemStack[9];
                Arrays.setAll(inputs, i -> new ItemStack(Items.EMERALD));
                var recipe = level.getServer().getRecipeManager().getRecipeFor(RecipeType.CRAFTING,
                    CraftingInput.of(3, 3, Arrays.asList(inputs)), level).orElseThrow();
                provider.getLogic().getPatternInv().setItemDirect(0, PatternDetailsHelper.encodeCraftingPattern(
                    recipe, inputs, new ItemStack(Items.EMERALD_BLOCK), false, false));
                provider.getLogic().updatePatterns();
            }
            case "seed" -> System.out.println("CRAFT inserted=" + inv.insert(input, 13, Actionable.MODULATE, source));
            case "plan" -> {
                System.out.println("CRAFT available=" + service.isCraftable(output));
                var requester = new ICraftingSimulationRequester() {
                    public IActionSource getActionSource() { return source; }
                    public IGridNode getGridNode() { return node; }
                };
                plan = service.beginCraftingCalculation(level, requester, output, 1, CalculationStrategy.REPORT_MISSING_ITEMS);
            }
            case "submit" -> {
                if (!plan.isDone()) throw new IllegalStateException("Plan not ready");
                System.out.println("CRAFT plan=" + plan.get());
                var result = service.submitJob(plan.get(), null, null, false, source);
                System.out.println("CRAFT submitted=" + result.successful() + " " + result);
            }
            case "read" -> System.out.println("CRAFT emerald=" + inv.extract(input, 64, Actionable.SIMULATE, source)
                + " block=" + inv.extract(output, 64, Actionable.SIMULATE, source));
        }
    }
}
