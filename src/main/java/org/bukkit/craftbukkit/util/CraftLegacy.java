package org.bukkit.craftbukkit.util;

import java.util.Arrays;
import org.bukkit.Material;
import org.bukkit.material.MaterialData;

/**
 * @deprecated legacy use only
 */
@Deprecated
public final class CraftLegacy {

    private CraftLegacy() {
    }

    public static Material fromLegacy(Material material) {
        if (material == null || !material.isLegacy()) {
            return material;
        }

        return org.bukkit.craftbukkit.legacy.CraftLegacy.fromLegacy(material);
    }

    public static Material fromLegacy(MaterialData materialData) {
        return org.bukkit.craftbukkit.legacy.CraftLegacy.fromLegacy(materialData);
    }

    public static Material[] modern_values() {
        // Blast start - the materials of mods follow the legacy ones
        final Material[] values = Material.values();
        final int legacy = Material.LEGACY_AIR.ordinal();
        final Material[] modern = Arrays.copyOf(values, legacy + values.length - LEGACY_END);
        System.arraycopy(values, LEGACY_END, modern, legacy, values.length - LEGACY_END);
        return modern;
    }

    private static final int LEGACY_END = legacyEnd();

    private static int legacyEnd() {
        final Material[] values = Material.values();
        int end = Material.LEGACY_AIR.ordinal();
        while (end < values.length && values[end].isLegacy()) {
            ++end;
        }
        return end;
        // Blast end - the materials of mods follow the legacy ones
    }

    public static int modern_ordinal(Material material) {
        if (material.isLegacy()) {
            // SPIGOT-4002: Fix for eclipse compiler manually compiling in default statements to lookupswitch
            throw new NoSuchFieldError("Legacy field ordinal: " + material);
        }

        // Blast start - the index in modern_values
        final int ordinal = material.ordinal();
        return ordinal < LEGACY_END ? ordinal : ordinal - LEGACY_END + Material.LEGACY_AIR.ordinal();
        // Blast end - the index in modern_values
    }
}
