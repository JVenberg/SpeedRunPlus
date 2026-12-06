package com.fx.srp.util.ui;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.Objects;

/** Sidebar text pointing a player at a location. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class Bearing {

    private static final String[] ARROWS = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};

    /** Arrow and distance when in the viewer's world, otherwise the target's dimension; then optionally x and z. */
    public static String describe(Player viewer, Location to, boolean withCoords) {
        Location from = viewer.getLocation();
        StringBuilder line = new StringBuilder();
        if (Objects.equals(from.getWorld(), to.getWorld())) {
            double dx = to.getX() - from.getX();
            double dz = to.getZ() - from.getZ();
            long distance = Math.round(Math.sqrt(dx * dx + dz * dz));
            line.append(ChatColor.WHITE).append(arrow(from.getYaw(), dx, dz, distance))
                    .append(' ').append(ChatColor.GRAY).append(distance).append('m');
        } else {
            line.append(ChatColor.LIGHT_PURPLE).append(dimensionName(to.getWorld()));
        }
        if (withCoords) {
            line.append(' ').append(ChatColor.DARK_GRAY).append(to.getBlockX()).append(' ').append(to.getBlockZ());
        }
        return line.toString();
    }

    /** Dimension, then x, y and z, for chat. */
    public static String coordinates(Location location) {
        return dimensionName(location.getWorld()) + " " + location.getBlockX() + " " + location.getBlockY()
                + " " + location.getBlockZ();
    }

    public static String dimensionName(World world) {
        if (world == null) return "?";
        switch (world.getEnvironment()) {
            case NETHER: return "Nether";
            case THE_END: return "End";
            default: return "Overworld";
        }
    }

    // Minecraft yaw 0 faces +z and grows clockwise, so the target's yaw is atan2(-dx, dz)
    private static String arrow(float viewerYaw, double dx, double dz, long distance) {
        if (distance < 2) return "•";
        double targetYaw = Math.toDegrees(Math.atan2(-dx, dz));
        double relative = ((targetYaw - viewerYaw) % 360 + 360) % 360;
        return ARROWS[(int) Math.round(relative / 45) % ARROWS.length];
    }
}
