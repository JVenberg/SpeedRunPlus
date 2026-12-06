package com.fx.srp.listeners;

import com.fx.srp.commands.Action;
import com.fx.srp.commands.GameMode;
import com.fx.srp.managers.GameManager;
import com.fx.srp.model.run.ISpeedrun;
import com.fx.srp.model.run.Speedrun;
import lombok.AllArgsConstructor;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * Listener responsible for restricting command execution while a player
 * is participating in an active SpeedRunPlus run.
 *
 * <p>
 * This listener intercepts all player-issued commands at a high priority
 * and prevents execution of commands that are not explicitly allowed
 * during an active run.
 * </p>
 *
 * <p>
 * Administrators (players with the {@code srp.admin} permission) are
 * exempt from all restrictions enforced by this listener.
 * </p>
 */
@AllArgsConstructor
public class CommandListener implements Listener {

    private final GameManager gameManager;


    /**
     * Intercepts all player-issued commands and cancels execution if
     * the player is currently in an active run and the command is not
     * explicitly allowed.
     *
     * @param event the command preprocess event fired by Bukkit
     */
    @SuppressWarnings("unused")
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();

        // Admins bypass command restrictions
        if (player.hasPermission("srp.admin")) return;

        // Player must be in an active run
        Optional<Speedrun> run = gameManager.getActiveRun(player);
        if (run.isEmpty()) return;

        if (isHelp(event.getMessage())) return;

        // If the run is not in a running state, block it
        if (!run.get().getState().equals(ISpeedrun.State.RUNNING)) {
            block(event, player, "Please wait...");
            return;
        }

        // Partially parse the command
        String[] parts = event.getMessage().substring(1).split(" ", 4);

        // If not a valid SRP command allowed during runs, block it
        if (parts.length < 3 || !"srp".equalsIgnoreCase(parts[0]) || !isValid(parts[1], parts[2])) {
            block(event, player,"You cannot use this command during a run!");
        }
    }

    // /srp, /srp help and /srp <mode> only print help
    private boolean isHelp(String message) {
        String[] parts = message.substring(1).trim().split("\\s+");
        if (!"srp".equalsIgnoreCase(parts[0])) return false;
        if (parts.length == 1) return true;
        if (parts.length != 2) return false;
        return "help".equalsIgnoreCase(parts[1])
                || Arrays.stream(GameMode.values()).anyMatch(mode -> mode.name().equalsIgnoreCase(parts[1]));
    }

    private boolean isValid(String gameModePart, String actionPart) {
        try {
            GameMode gameMode = GameMode.valueOf(gameModePart.toUpperCase(Locale.ROOT));
            Action action = Action.valueOf(actionPart.toUpperCase(Locale.ROOT));
            return gameMode.isAllowedDuringRun(action);
        }
        catch (IllegalArgumentException e) {
            return false;
        }
    }

    private void block(PlayerCommandPreprocessEvent event, Player player, String reason) {
        event.setCancelled(true);
        player.sendMessage(ChatColor.RED + reason);
    }
}
