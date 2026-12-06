package com.fx.srp.managers.practice;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.bukkit.StructureType;
import org.bukkit.World;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/** Places {@code /srp practice tp} can take you, with how far from them you land. */
@AllArgsConstructor
@Getter
public enum PracticeFeature {
    RUINED_PORTAL("ruined portal", StructureType.RUINED_PORTAL, false, 12, 35, 40, PracticeGoal.PORTAL, PracticeKit.PORTAL),
    VILLAGE("village", StructureType.VILLAGE, false, 30, 70, 32, PracticeGoal.PORTAL, PracticeKit.PORTAL),
    SHIPWRECK("shipwreck", StructureType.SHIPWRECK, false, 15, 40, 24, PracticeGoal.PORTAL, PracticeKit.PORTAL),
    TEMPLE("desert temple", StructureType.DESERT_PYRAMID, false, 20, 45, 32, PracticeGoal.PORTAL, PracticeKit.PORTAL),
    BASTION("bastion", StructureType.BASTION_REMNANT, true, 30, 80, 27, PracticeGoal.BASTION, PracticeKit.BASTION),
    FORTRESS("fortress", StructureType.NETHER_FORTRESS, true, 30, 80, 27, PracticeGoal.BLAZE_ROD, PracticeKit.FORTRESS),
    STRONGHOLD("stronghold", StructureType.STRONGHOLD, false, 10, 40, 32, PracticeGoal.END, PracticeKit.STRONGHOLD),
    END("End island", null, false, 0, 0, 0, PracticeGoal.DRAGON, PracticeKit.END);

    private final String displayName;
    private final StructureType structure;
    private final boolean nether;
    private final int minDistance;
    private final int maxDistance;
    /** Vanilla 1.16.1 spacing of the structure's placement grid, in chunks. */
    private final int spacing;
    private final PracticeGoal goal;
    private final PracticeKit kit;

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Placement-grid steps a locate needs to cover the world's border from any point inside it. */
    public int searchRadius(World world) {
        return (int) Math.ceil(world.getWorldBorder().getSize() / (Math.max(1, spacing) * 16.0)) + 1;
    }

    public static Optional<PracticeFeature> byId(String id) {
        return Arrays.stream(values()).filter(feature -> feature.id().equalsIgnoreCase(id)).findFirst();
    }
}
