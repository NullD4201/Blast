/*
 * Copyright (c) NeoForged and contributors
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package net.neoforged.neoforge.coremods;

import java.util.Map;
import net.neoforged.neoforgespi.transformation.ClassProcessorProvider;

public class NeoForgeCoreMod implements ClassProcessorProvider {
    @Override
    public void createProcessors(Context context, Collector collector) {
        collector.add(new ReplaceFieldWithGetterAccess("net.minecraft.world.level.biome.Biome", Map.of(
            "climateSettings", "getModifiedClimateSettings",
            "specialEffects", "getModifiedSpecialEffects",
            "attributes", "getModifiedEnvironmentAttributes")));
        collector.add(new ReplaceFieldWithGetterAccess("net.minecraft.world.level.levelgen.structure.Structure", Map.of(
            "settings", "getModifiedStructureSettings")));
        collector.add(new ReplaceFieldWithGetterAccess("net.minecraft.world.level.block.FlowerPotBlock", Map.of(
            "potted", "getPotted")));
        collector.add(new ReplaceFieldWithGetterAccess("net.minecraft.world.entity.Entity", Map.of(
            "type", "getType")));
        collector.add(new ReplaceFieldWithGetterAccess("net.minecraft.world.level.block.entity.BlockEntity", Map.of(
            "type", "getType")));

        collector.add(new MethodRedirector());
        collector.add(new blast.mixin.MixinControl()); // Blast - compatibility gate
        collector.add(new blast.compat.VanillaBridges()); // Blast - methods of vanilla for mods
        collector.add(new blast.compat.VanillaOverrides()); // Blast - methods of vanilla for mods
        collector.add(new blast.compat.GrowingEnums()); // Blast - enum constants for the content of mods
    }
}
