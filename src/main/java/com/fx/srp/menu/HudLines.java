package com.fx.srp.menu;

import com.fx.srp.Game;
import com.fx.srp.model.TriangulationResult;
import org.bukkit.ChatColor;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Optional;

/** Lines the client mod draws under its coordinates, sent as the snapshot's hud. */
final class HudLines {

    private final Game game;

    HudLines(Game game) {
        this.game = game;
    }

    List<String> build(Player player) {
        World.Environment environment = player.getWorld().getEnvironment();
        if (environment == World.Environment.THE_END) return List.of();
        return stronghold(player).map(result -> List.of(strongholdLine(result, environment))).orElse(List.of());
    }

    // An active runner's own throws, else their practice throws; stopped runs have neither
    private Optional<TriangulationResult> stronghold(Player player) {
        return game.runs().runner(player).map(runner -> runner.getEyeThrows().getStronghold())
                .orElseGet(() -> game.practice().getStronghold(player));
    }

    private static String strongholdLine(TriangulationResult result, World.Environment environment) {
        String overworld = blocks(result.getOverworld());
        String nether = blocks(result.getNether());
        if (environment == World.Environment.NETHER) {
            return labelled("Stronghold", nether) + aside("Overworld", overworld);
        }
        return labelled("Stronghold", overworld) + aside("Nether", nether);
    }

    private static String labelled(String label, String value) {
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
