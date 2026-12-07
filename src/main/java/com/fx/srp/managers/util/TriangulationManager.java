package com.fx.srp.managers.util;

import com.fx.srp.util.Chat;
import com.fx.srp.config.Settings;
import com.fx.srp.model.EyeThrow;
import com.fx.srp.model.EyeThrows;
import com.fx.srp.model.TriangulationResult;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.util.Buttons;
import com.fx.srp.util.triangulation.AssistedProbabilisticTriangulation;
import com.fx.srp.util.triangulation.DeterministicTriangulation;
import com.fx.srp.util.triangulation.ProbabilisticTriangulation;
import com.fx.srp.util.triangulation.TriangulationStrategy;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.ChatColor;
import org.bukkit.entity.EnderSignal;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.Locale;

/**
 * Manages the assisted triangulation.
 * <p>
 * The {@code TriangulationManager} is responsible for determining the underlying algorithm used to
 * triangulate the stronghold with various levels of assistance and variance.
 * <p>
 */
public class TriangulationManager {

    private final Settings settings;

    public TriangulationManager(Settings settings) {
        this.settings = settings;
    }

    /**
     * Perform assisted triangulation.
     *
     * <p> Records each eye throw, and provides feedback to the player based on the amount of throws made. On the
     * second eye throw, the stronghold coordinates in overworld and nether coordinates are given to the player.
     * </p>
     *
     * @param speedrunner the speedrunner whose performing the triangulation
     */
    public void tryTriangulation(Speedrunner speedrunner) {
        tryTriangulation(speedrunner.getPlayer(), speedrunner.getEyeThrows());
    }

    /** Triangulates from any player's throws, such as the practice grounds' own, and remembers the result. */
    public void tryTriangulation(Player player, EyeThrows eyeThrows) {
        // Get the triangulation strategy to use for triangulation
        TriangulationStrategy triangulationStrategy = getTriangulationStrategy();
        if (triangulationStrategy == null) return;

        // Determine whether enough info has been recorded for performing triangulation based on the strategy
        if (!triangulationStrategy.isReady(eyeThrows.getThrows())) return;

        // Trigger triangulation on the second eye thrown and on any subsequent eye throw
        TriangulationResult triangulationResult = triangulationStrategy.triangulate(eyeThrows.getThrows());

        // On failed triangulation
        if (triangulationResult == null){
            TextComponent failed = new TextComponent(ChatColor.RED
                    + "Triangulation failed! Try moving more blocks between throws! ");
            failed.addExtra(resetButton());
            player.spigot().sendMessage(failed);
            return;
        }

        // On successful triangulation
        eyeThrows.setStronghold(triangulationResult);
        Vector overworld = triangulationResult.getOverworld();
        Vector nether = triangulationResult.getNether();
        Double confidence = triangulationResult.getConfidence();
        sendTriangulationMessage(player, overworld, nether, confidence);
    }

    /** Records an eye the player threw, then sends help or triangulates as the throws allow. */
    public void addThrow(Player player, EyeThrows eyeThrows, EnderSignal eye) {
        eyeThrows.add(new EyeThrow(eye.getUniqueId(), player, eye.getLocation(), eye.getTargetLocation(),
                System.currentTimeMillis(), null, null, eye.getDropItem()));
        if (eyeThrows.size() == 1) sendFirstEyeMessage(player);
        if (eyeThrows.size() > 2) Chat.info(player, "Recalculating the stronghold location...");
        tryTriangulation(player, eyeThrows);
    }

    /**
     * Restart assisted triangulation for a given speedrunner
     */
    public void resetTriangulation(Speedrunner speedrunner) {
        resetTriangulation(speedrunner.getPlayer(), speedrunner.getEyeThrows());
    }

    public void resetTriangulation(Player player, EyeThrows eyeThrows) {
        if (!settings.assistedTriangulation) return;

        eyeThrows.clear();
        Chat.info(player, "Triangulation has reset! Throw an Eye of Ender to start triangulation!");
    }

    private void sendFirstEyeMessage(Player player) {
        if (!settings.assistedTriangulation) return;
        TriangulationStrategy triangulationStrategy = getTriangulationStrategy();
        if (triangulationStrategy == null) return;
        Chat.info(player, triangulationStrategy.getFirstEyeMessage());
    }

    private TriangulationStrategy getTriangulationStrategy() {
        // Get the configured triangulation strategy
        String strategy = settings.triangulationStrategy;

        // Triangulate using the specified strategy
        switch (strategy.toUpperCase(Locale.ROOT)) {
            // Deterministic triangulation (no variance)
            case "DETERMINISTIC": return new DeterministicTriangulation();

            // Assisted Probabilistic-based triangulation
            case "ASSISTED-PROBABILISTIC": return new AssistedProbabilisticTriangulation();

            // Probabilistic-based triangulation
            case "PROBABILISTIC": return new ProbabilisticTriangulation();

            // No strategy is set
            default: return null;
        }
    }

    private void sendTriangulationMessage(Player player, Vector overworld, Vector nether, Double confidence) {
        ChatColor yellow = ChatColor.YELLOW;
        ChatColor bold = ChatColor.BOLD;
        ChatColor reset = ChatColor.RESET;
        ChatColor green = ChatColor.GREEN;
        ChatColor gold = ChatColor.GOLD;
        ChatColor darkRed = ChatColor.DARK_RED;
        ChatColor red = ChatColor.RED;

        // Overworld
        String overworldMsg = String.format(
                "    Overworld -> X: %s %.0f %s, Z: %s %.0f",
                green, overworld.getX(), yellow, green, overworld.getZ()
        );

        // Nether
        String netherMsg = String.format(
                "    Nether -> X: %s %.0f %s, Z: %s %.0f",
                green, nether.getX(), yellow, green, nether.getZ()
        );

        StringBuilder message = new StringBuilder();
        message.append(yellow).append("\nStronghold located:\n")
                .append(overworldMsg).append("\n")
                .append(yellow).append(netherMsg);

        // Confidence (only if present)
        if (confidence != null) {
            ChatColor confidenceColor =
                    confidence > 94 ? green:
                    confidence > 84 ? yellow:
                    confidence > 70 ? gold:
                    confidence > 60 ? darkRed:
                    red;

            String confidenceFlavor =
                    confidence > 98 ? bold + "Perfect" + reset:
                    confidence > 94 ? "Excellent":
                    confidence > 84 ? "Good":
                    confidence > 70 ? "OK":
                    confidence > 60 ? "Uncertain":
                    "Bad";

            String confidenceMsg = String.format(
                    "    Confidence: %s %.0f%% (%s)",
                    confidenceColor, confidence, confidenceFlavor
            );
            message.append("\n").append(yellow).append(confidenceMsg);
        }

        player.sendMessage(message.toString());
        player.spigot().sendMessage(resetButton());
    }

    private static TextComponent resetButton() {
        return Buttons.of(ChatColor.AQUA + "[Reset]", "/srp triangulation reset",
                "Forget your eye throws and start over");
    }
}
