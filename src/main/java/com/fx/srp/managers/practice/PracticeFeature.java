package com.fx.srp.managers.practice;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.bukkit.StructureType;
import org.bukkit.World;

import java.util.Arrays;
import java.util.Optional;

/** Places {@code /srp practice tp} can take you, with how far from them you land. */
@AllArgsConstructor
@Getter
public enum PracticeFeature {
    RUINED_PORTAL("ruined_portal", "ruined portal", StructureType.RUINED_PORTAL, false, 12, 35, 40, PracticeGoal.PORTAL, PracticeKit.PORTAL),
    VILLAGE("village", "village", StructureType.VILLAGE, false, 30, 70, 32, PracticeGoal.PORTAL, PracticeKit.PORTAL),
    SHIPWRECK("shipwreck", "shipwreck", StructureType.SHIPWRECK, false, 15, 40, 24, PracticeGoal.PORTAL, PracticeKit.PORTAL),
    TEMPLE("temple", "desert temple", StructureType.DESERT_PYRAMID, false, 20, 45, 32, PracticeGoal.PORTAL, PracticeKit.PORTAL),
    BASTION("bastion", "bastion", StructureType.BASTION_REMNANT, true, 30, 80, 27, PracticeGoal.BASTION, PracticeKit.BASTION),
    FORTRESS("fortress", "fortress", StructureType.NETHER_FORTRESS, true, 30, 80, 27, PracticeGoal.BLAZE_ROD, PracticeKit.FORTRESS),
    STRONGHOLD("stronghold", "stronghold", StructureType.STRONGHOLD, false, 10, 40, 32, PracticeGoal.END, PracticeKit.STRONGHOLD),
    // Distances are blocks between the landing and the portal room
    INSIDE("stronghold inside", "portal room", StructureType.STRONGHOLD, false, 30, 112, 32, PracticeGoal.ROOM, PracticeKit.STRONGHOLD),
    HUNT("stronghold hunt", "stronghold hunt", StructureType.STRONGHOLD, false, 700, 1500, 32, PracticeGoal.HUNT, PracticeKit.STRONGHOLD),
    // Distances are overworld blocks between the stronghold and the landing's portal exit
    BLIND("stronghold blind", "blind travel", StructureType.STRONGHOLD, true, 900, 2400, 32, PracticeGoal.HUNT, PracticeKit.BLIND),
    END("end", "End island", null, false, 0, 0, 0, PracticeGoal.DRAGON, PracticeKit.END);

    /** The words after {@code /srp practice tp}. */
    private final String id;
    private final String displayName;
    private final StructureType structure;
    /** Whether the player lands in the nether. */
    private final boolean nether;
    private final int minDistance;
    private final int maxDistance;
    /** Vanilla 1.16.1 spacing of the structure's placement grid, in chunks. */
    private final int spacing;
    private final PracticeGoal goal;
    private final PracticeKit kit;

    /** The personal best key, without spaces. */
    public String key() {
        return id.replace(' ', '-');
    }

    /** Whether the structure itself is in the nether, not only the landing. */
    public boolean isNetherStructure() {
        return nether && structure != StructureType.STRONGHOLD;
    }

    /** A stronghold drill that starts far away and is found with eyes. */
    public boolean isHunt() {
        return this == HUNT || this == BLIND;
    }

    /** Placement-grid steps a locate needs to cover the world's border from any point inside it. */
    public int searchRadius(World world) {
        return (int) Math.ceil(world.getWorldBorder().getSize() / (Math.max(1, spacing) * 16.0)) + 1;
    }

    public static Optional<PracticeFeature> byId(String id) {
        return Arrays.stream(values()).filter(feature -> feature.id.equalsIgnoreCase(id)).findFirst();
    }
}
