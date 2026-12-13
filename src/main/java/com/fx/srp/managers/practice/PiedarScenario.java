package com.fx.srp.managers.practice;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.bukkit.Material;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/** What the piedar range hides, and how far from the start. */
@AllArgsConstructor
@Getter
public enum PiedarScenario {
    // Distances are in chunks, between the start chunk and the target's
    TREASURE("treasure", "Buried chest", "2 to 4 chunks", Material.CHEST, 2, 4, 0),
    FAR("far", "Far chest", "5 to 8 chunks", Material.CHEST, 5, 8, 0),
    DECOYS("decoys", "Chest + decoys", "only 9, 9 counts", Material.CHEST, 2, 5, 2),
    SPAWNER("spawner", "Spawner", "deep, 3 to 6 chunks", Material.SPAWNER, 3, 6, 0);

    private final String id;
    private final String title;
    private final String detail;
    private final Material target;
    private final int minChunks;
    private final int maxChunks;
    /** Chests buried away from the chunk's 9, 9, which are never the answer. */
    private final int decoys;

    public Drill drill() {
        return Drill.of(this);
    }

    public static Optional<PiedarScenario> byId(String id) {
        return Arrays.stream(values()).filter(scenario -> scenario.id.equalsIgnoreCase(id)).findFirst();
    }

    public static List<String> ids() {
        return Arrays.stream(values()).map(PiedarScenario::getId).collect(Collectors.toList());
    }
}
