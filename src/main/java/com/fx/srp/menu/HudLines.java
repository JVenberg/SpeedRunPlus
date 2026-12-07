package com.fx.srp.menu;

import com.fx.srp.managers.GameManager;
import com.fx.srp.model.TriangulationResult;
import org.bukkit.ChatColor;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Lines the SpeedRunPlus client mod draws under its coordinates, sent as the snapshot's {@code hud}.
 *
 * <p>The client draws them as they are, so the server decides what the HUD shows.</p>
 */
class HudLines {

    private final GameManager gameManager;

    HudLines(GameManager gameManager) {
        this.gameManager = gameManager;
    }

    List<String> build(Player player) {
        List<String> lines = new ArrayList<>();
        World.Environment environment = player.getWorld().getEnvironment();
        if (environment != World.Environment.THE_END) {
            gameManager.getStronghold(player).ifPresent(result -> lines.add(stronghold(result, environment)));
        }
        return lines;
    }

    private static String stronghold(TriangulationResult result, World.Environment environment) {
        String overworld = blocks(result.getOverworld());
        String nether = blocks(result.getNether());
        if (environment == World.Environment.NETHER) return line("Stronghold", nether) + aside("Overworld", overworld);
        return line("Stronghold", overworld) + aside("Nether", nether);
    }

    private static String line(String label, String value) {
        return ChatColor.GRAY + label + " " + ChatColor.WHITE + value;
    }

    private static String aside(String label, String value) {
        return ChatColor.GRAY + " (" + label + " " + ChatColor.WHITE + value + ChatColor.GRAY + ")";
    }

    private static String blocks(Vector position) {
        return block(position.getX()) + " " + block(position.getZ());
    }

    // Rounds like the triangulation chat message's %.0f, so both show the same numbers
    private static int block(double coordinate) {
        return BigDecimal.valueOf(coordinate).setScale(0, RoundingMode.HALF_UP).intValue();
    }
}
