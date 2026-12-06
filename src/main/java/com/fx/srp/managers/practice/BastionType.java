package com.fx.srp.managers.practice;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.bukkit.Material;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/** The four bastion layouts, told apart by the loot tables of their chests. */
@AllArgsConstructor
public enum BastionType {
    TREASURE("chests/bastion_treasure"),
    BRIDGE("chests/bastion_bridge"),
    HOGLIN("chests/bastion_hoglin_stable"),
    HOUSING("chests/bastion_other");

    // Polished and gilded blackstone only generate in bastions
    private static final Set<Material> BLOCKS = EnumSet.of(
            Material.POLISHED_BLACKSTONE_BRICKS, Material.CRACKED_POLISHED_BLACKSTONE_BRICKS,
            Material.POLISHED_BLACKSTONE, Material.CHISELED_POLISHED_BLACKSTONE, Material.GILDED_BLACKSTONE,
            Material.POLISHED_BLACKSTONE_BRICK_SLAB, Material.POLISHED_BLACKSTONE_BRICK_STAIRS,
            Material.POLISHED_BLACKSTONE_SLAB, Material.POLISHED_BLACKSTONE_STAIRS);

    @Getter private final String lootTable;

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static boolean isBastionBlock(Material material) {
        return BLOCKS.contains(material);
    }

    public static Optional<BastionType> byId(String id) {
        return Arrays.stream(values()).filter(type -> type.id().equalsIgnoreCase(id)).findFirst();
    }

    public static Optional<BastionType> byLootTable(String path) {
        return Arrays.stream(values()).filter(type -> type.lootTable.equals(path)).findFirst();
    }
}
