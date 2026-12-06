package com.fx.srp.model.player;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * A runner's in-run state, kept while their run is stopped and they wait in the lobby.
 */
public final class RunSnapshot {

    // The endless, hidden jump boost a pause uses to pin players in place
    private static final int FREEZE_DURATION = Integer.MAX_VALUE / 2;

    private ItemStack[] contents;
    private String world;
    private double x;
    private double y;
    private double z;
    private float yaw;
    private float pitch;
    private String bedWorld;
    private double bedX;
    private double bedY;
    private double bedZ;
    private double health;
    private int food;
    private float saturation;
    private int level;
    private float exp;
    private GameMode gameMode;
    private List<PotionEffect> effects = new ArrayList<>();

    private RunSnapshot() {
    }

    /**
     * Records a player's state.
     *
     * @param player the player
     * @param at     where they are in the run, which can differ from where they are now
     * @return the snapshot
     */
    public static RunSnapshot capture(Player player, Location at) {
        RunSnapshot snapshot = new RunSnapshot();
        snapshot.contents = player.getInventory().getContents().clone();
        snapshot.world = at.getWorld() != null ? at.getWorld().getName() : null;
        snapshot.x = at.getX();
        snapshot.y = at.getY();
        snapshot.z = at.getZ();
        snapshot.yaw = at.getYaw();
        snapshot.pitch = at.getPitch();
        Location bed = player.getBedSpawnLocation();
        if (bed != null && bed.getWorld() != null) {
            snapshot.bedWorld = bed.getWorld().getName();
            snapshot.bedX = bed.getX();
            snapshot.bedY = bed.getY();
            snapshot.bedZ = bed.getZ();
        }
        snapshot.health = player.getHealth();
        snapshot.food = player.getFoodLevel();
        snapshot.saturation = player.getSaturation();
        snapshot.level = player.getLevel();
        snapshot.exp = player.getExp();
        snapshot.gameMode = player.getGameMode();
        snapshot.effects = player.getActivePotionEffects().stream()
                .filter(effect -> !(effect.getType().equals(PotionEffectType.JUMP) && effect.getDuration() >= FREEZE_DURATION))
                .collect(Collectors.toList());
        return snapshot;
    }

    /** Puts the player back where they were, with what they had. */
    public void apply(Player player) {
        World target = world != null ? Bukkit.getWorld(world) : null;
        if (target != null) {
            player.leaveVehicle();
            player.teleport(new Location(target, x, y, z, yaw, pitch));
        }
        player.getInventory().setContents(contents);
        player.setGameMode(gameMode);
        AttributeInstance maxHealth = player.getAttribute(Attribute.GENERIC_MAX_HEALTH);
        double max = maxHealth != null ? maxHealth.getValue() : 20.0;
        player.setHealth(health > 0 ? Math.min(health, max) : max);
        player.setFoodLevel(food);
        player.setSaturation(saturation);
        player.setLevel(level);
        player.setExp(exp);
        player.getActivePotionEffects().forEach(effect -> player.removePotionEffect(effect.getType()));
        effects.forEach(player::addPotionEffect);
        World bed = bedWorld != null ? Bukkit.getWorld(bedWorld) : null;
        player.setBedSpawnLocation(bed != null ? new Location(bed, bedX, bedY, bedZ) : null, true);
    }

    /** Writes the snapshot into a section of a YAML file. */
    public void write(ConfigurationSection section) {
        section.set("contents.size", contents.length);
        for (int i = 0; i < contents.length; i++) {
            if (contents[i] != null) section.set("contents." + i, contents[i]);
        }
        section.set("world", world);
        section.set("x", x);
        section.set("y", y);
        section.set("z", z);
        section.set("yaw", (double) yaw);
        section.set("pitch", (double) pitch);
        if (bedWorld != null) {
            section.set("bed.world", bedWorld);
            section.set("bed.x", bedX);
            section.set("bed.y", bedY);
            section.set("bed.z", bedZ);
        }
        section.set("health", health);
        section.set("food", food);
        section.set("saturation", (double) saturation);
        section.set("level", level);
        section.set("exp", (double) exp);
        section.set("game-mode", gameMode.name());
        section.set("effects", effects);
    }

    /** Reads a snapshot written by {@link #write}. */
    public static RunSnapshot read(ConfigurationSection section) {
        RunSnapshot snapshot = new RunSnapshot();
        snapshot.contents = new ItemStack[section.getInt("contents.size")];
        for (int i = 0; i < snapshot.contents.length; i++) {
            snapshot.contents[i] = section.getItemStack("contents." + i);
        }
        snapshot.world = section.getString("world");
        snapshot.x = section.getDouble("x");
        snapshot.y = section.getDouble("y");
        snapshot.z = section.getDouble("z");
        snapshot.yaw = (float) section.getDouble("yaw");
        snapshot.pitch = (float) section.getDouble("pitch");
        snapshot.bedWorld = section.getString("bed.world");
        snapshot.bedX = section.getDouble("bed.x");
        snapshot.bedY = section.getDouble("bed.y");
        snapshot.bedZ = section.getDouble("bed.z");
        snapshot.health = section.getDouble("health", 20.0);
        snapshot.food = section.getInt("food", 20);
        snapshot.saturation = (float) section.getDouble("saturation");
        snapshot.level = section.getInt("level");
        snapshot.exp = (float) section.getDouble("exp");
        snapshot.gameMode = GameMode.valueOf(section.getString("game-mode", GameMode.SURVIVAL.name()));
        List<?> effects = section.getList("effects", List.of());
        effects.stream().filter(PotionEffect.class::isInstance).map(PotionEffect.class::cast).forEach(snapshot.effects::add);
        return snapshot;
    }
}
