package com.fx.srp.managers.practice;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.bukkit.StructureType;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/** Places {@code /srp practice tp} can take you, with how far from them you land. */
@AllArgsConstructor
@Getter
public enum PracticeFeature {
    RUINED_PORTAL("ruined portal", StructureType.RUINED_PORTAL, false, 12, 35, 40, PracticeGoal.PORTAL, PracticeKit.PORTAL),
    VILLAGE("village", StructureType.VILLAGE, false, 30, 70, 48, PracticeGoal.PORTAL, PracticeKit.PORTAL),
    SHIPWRECK("shipwreck", StructureType.SHIPWRECK, false, 15, 40, 48, PracticeGoal.PORTAL, PracticeKit.PORTAL),
    TEMPLE("desert temple", StructureType.DESERT_PYRAMID, false, 20, 45, 64, PracticeGoal.PORTAL, PracticeKit.PORTAL),
    BASTION("bastion", StructureType.BASTION_REMNANT, true, 30, 80, 20, PracticeGoal.BASTION, PracticeKit.BASTION),
    FORTRESS("fortress", StructureType.NETHER_FORTRESS, true, 30, 80, 20, PracticeGoal.BLAZE_ROD, PracticeKit.FORTRESS),
    STRONGHOLD("stronghold", StructureType.STRONGHOLD, false, 10, 40, 100, PracticeGoal.END, PracticeKit.STRONGHOLD),
    END("End island", null, false, 0, 0, 0, PracticeGoal.DRAGON, PracticeKit.END);

    private final String displayName;
    private final StructureType structure;
    private final boolean nether;
    private final int minDistance;
    private final int maxDistance;
    /** Search radius for locating, in chunks. */
    private final int searchRadius;
    private final PracticeGoal goal;
    private final PracticeKit kit;

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Optional<PracticeFeature> byId(String id) {
        return Arrays.stream(values()).filter(feature -> feature.id().equalsIgnoreCase(id)).findFirst();
    }
}
