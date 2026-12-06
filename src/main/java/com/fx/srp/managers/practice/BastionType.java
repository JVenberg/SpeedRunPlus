package com.fx.srp.managers.practice;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/** The four bastion layouts, told apart by the loot tables of their chests. */
@AllArgsConstructor
public enum BastionType {
    TREASURE("chests/bastion_treasure"),
    BRIDGE("chests/bastion_bridge"),
    HOGLIN("chests/bastion_hoglin_stable"),
    HOUSING("chests/bastion_other");

    @Getter private final String lootTable;

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Optional<BastionType> byId(String id) {
        return Arrays.stream(values()).filter(type -> type.id().equalsIgnoreCase(id)).findFirst();
    }

    public static Optional<BastionType> byLootTable(String path) {
        return Arrays.stream(values()).filter(type -> type.lootTable.equals(path)).findFirst();
    }
}
