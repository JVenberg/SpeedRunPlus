package com.fx.srp.managers.util;

import com.fx.srp.config.ConfigHandler;
import com.fx.srp.model.EyeThrows;
import com.fx.srp.model.TriangulationResult;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.util.Buttons;
import com.fx.srp.util.triangulation.AssistedProbabilisticTriangulation;
import com.fx.srp.util.triangulation.DeterministicTriangulation;
import com.fx.srp.util.triangulation.ProbabilisticTriangulation;
import com.fx.srp.util.triangulation.TriangulationStrategy;
import lombok.NoArgsConstructor;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.ChatColor;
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
@NoArgsConstructor
public class TriangulationManager {

    private final ConfigHandler configHandler = ConfigHandler.getInstance();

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
            TextComponent failed = new TextComponent(ChatColor.RED + "Triangulation failed! Try moving more blocks between throws! ");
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

    /**
     * Restart assisted triangulation for a given speedrunner
     */
    public void resetTriangulation(Speedrunner speedrunner) {
        resetTriangulation(speedrunner.getPlayer(), speedrunner.getEyeThrows());
    }

    public void resetTriangulation(Player player, EyeThrows eyeThrows) {
        if (!configHandler.isAssistedTriangulation()) return;

        eyeThrows.clear();
        player.sendMessage(ChatColor.YELLOW + "Triangulation has reset! Throw an Eye of Ender to start triangulation!");
    }

    /**
     * Send a help message on the first eye throw
     */
    public void sendFirstEyeMessage(Speedrunner speedrunner){
        sendFirstEyeMessage(speedrunner.getPlayer());
    }

    public void sendFirstEyeMessage(Player player){
        if (!configHandler.isAssistedTriangulation()) return;

        TriangulationStrategy triangulationStrategy = getTriangulationStrategy();
        if (triangulationStrategy == null) return;

        // Send the help message
        player.sendMessage(ChatColor.YELLOW + triangulationStrategy.getFirstEyeMessage());
    }

    /**
     * Send a help message on subsequent eye throws after the second
     */
    public void sendRecalculationMessage(Speedrunner speedrunner){
        sendRecalculationMessage(speedrunner.getPlayer());
    }

    public void sendRecalculationMessage(Player player){
        player.sendMessage(ChatColor.YELLOW + "Recalculating the stronghold location...");
    }

    private TriangulationStrategy getTriangulationStrategy() {
        // Get the configured triangulation strategy
        String strategy = configHandler.getAssistedTriangulationStrategy();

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
        return Buttons.of(ChatColor.AQUA + "[Reset]", "/srp triangulation reset", "Forget your eye throws and start over");
    }
}
