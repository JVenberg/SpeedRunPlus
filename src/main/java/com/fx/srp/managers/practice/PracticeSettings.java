package com.fx.srp.managers.practice;

import lombok.Getter;
import org.bukkit.configuration.ConfigurationSection;

import java.util.LinkedHashMap;
import java.util.Map;

/** The {@code settings:} block of practice.yml: how many practice sets stay loaded, and for how long. */
@Getter
public final class PracticeSettings {

    private static final Map<String, Object> DEFAULTS = new LinkedHashMap<>();

    static {
        DEFAULTS.put("max-loaded-sets", 2);
        DEFAULTS.put("unload-after-seconds", 300);
        DEFAULTS.put("unload-after-run-start-seconds", 60);
        DEFAULTS.put("delete-after-hours", 72);
        DEFAULTS.put("max-stored-sets", 12);
        DEFAULTS.put("delete-on-disband", false);
        DEFAULTS.put("view-distance", 8);
        DEFAULTS.put("no-tick-view-distance", -1);
        DEFAULTS.put("keep-spawn-loaded", false);
        DEFAULTS.put("build-step-gap-ticks", 2);
        DEFAULTS.put("rebuild-delay-seconds", 5);
        DEFAULTS.put("rebuild-cooldown-seconds", 30);
        DEFAULTS.put("return-on-join", true);
        DEFAULTS.put("border.overworld-min-half", 1500);
        DEFAULTS.put("border.overworld-max-half", 3000);
        DEFAULTS.put("border.stronghold-margin", 160);
        DEFAULTS.put("border.nether-size", 4000);
        DEFAULTS.put("border.end-size", 512);
    }

    private final int maxLoadedSets;
    private final int unloadAfterSeconds;
    private final int unloadAfterRunStartSeconds;
    private final int deleteAfterHours;
    private final int maxStoredSets;
    private final boolean deleteOnDisband;
    private final int viewDistance;
    private final int noTickViewDistance;
    private final boolean keepSpawnLoaded;
    private final int buildStepGapTicks;
    private final int rebuildDelaySeconds;
    private final int rebuildCooldownSeconds;
    private final boolean returnOnJoin;
    private final double overworldMinHalf;
    private final double overworldMaxHalf;
    private final double strongholdMargin;
    private final double netherSize;
    private final double endSize;

    private PracticeSettings(ConfigurationSection section) {
        maxLoadedSets = Math.max(1, section.getInt("max-loaded-sets"));
        unloadAfterSeconds = Math.max(10, section.getInt("unload-after-seconds"));
        unloadAfterRunStartSeconds = Math.max(10, section.getInt("unload-after-run-start-seconds"));
        deleteAfterHours = Math.max(1, section.getInt("delete-after-hours"));
        maxStoredSets = Math.max(1, section.getInt("max-stored-sets"));
        deleteOnDisband = section.getBoolean("delete-on-disband");
        viewDistance = Math.max(2, Math.min(32, section.getInt("view-distance")));
        int noTick = section.getInt("no-tick-view-distance");
        noTickViewDistance = noTick < 2 ? -1 : Math.min(32, noTick);
        keepSpawnLoaded = section.getBoolean("keep-spawn-loaded");
        buildStepGapTicks = Math.max(1, section.getInt("build-step-gap-ticks"));
        rebuildDelaySeconds = Math.max(0, section.getInt("rebuild-delay-seconds"));
        rebuildCooldownSeconds = Math.max(0, section.getInt("rebuild-cooldown-seconds"));
        returnOnJoin = section.getBoolean("return-on-join");
        overworldMinHalf = section.getDouble("border.overworld-min-half");
        overworldMaxHalf = Math.max(overworldMinHalf, section.getDouble("border.overworld-max-half"));
        strongholdMargin = section.getDouble("border.stronghold-margin");
        netherSize = section.getDouble("border.nether-size");
        endSize = section.getDouble("border.end-size");
    }

    /** Writes any missing key into {@code section}; returns whether one was added. */
    public static boolean fillDefaults(ConfigurationSection section) {
        boolean added = false;
        for (Map.Entry<String, Object> entry : DEFAULTS.entrySet()) {
            if (section.isSet(entry.getKey())) continue;
            section.set(entry.getKey(), entry.getValue());
            added = true;
        }
        return added;
    }

    /** Reads the settings from a section that has every key, see {@link #fillDefaults}. */
    public static PracticeSettings of(ConfigurationSection section) {
        return new PracticeSettings(section);
    }

    public long unloadAfterMillis() {
        return unloadAfterSeconds * 1000L;
    }

    public long unloadAfterRunStartMillis() {
        return unloadAfterRunStartSeconds * 1000L;
    }

    public long deleteAfterMillis() {
        return deleteAfterHours * 3_600_000L;
    }
}
