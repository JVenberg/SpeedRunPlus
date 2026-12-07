package com.fx.srp.listeners;

import com.fx.srp.commands.Action;
import com.fx.srp.commands.GameMode;
import com.fx.srp.managers.GameManager;
import com.fx.srp.model.run.Speedrun;
import lombok.AllArgsConstructor;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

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

    // What a member of a stopped run can do from the lobby
    private static final Set<Action> STOPPED_RUN_ACTIONS = EnumSet.of(Action.RESUME, Action.SURRENDER, Action.STOP);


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
        Optional<Speedrun> run = gameManager.getActiveRun(player);
        if (run.isEmpty() && gameManager.getPracticeManager().isInGrounds(player)) expandPractice(event);
        if (expandShortcut(event, player, run.orElse(null))) return;

        // Admins bypass command restrictions
        if (player.hasPermission("srp.admin")) return;

        // Player must be in an active run
        if (run.isEmpty()) return;

        if (isHelp(event.getMessage())) return;

        // If the run is not in a running state, block it
        if (!run.get().isInProgress()) {
            block(event, player, "Please wait...");
            return;
        }

        // Partially parse the command
        String[] parts = event.getMessage().substring(1).split(" ", 4);
        if (isTriangulationReset(parts)) return;

        // If not a valid SRP command allowed during runs, block it
        if (parts.length < 3 || !"srp".equalsIgnoreCase(parts[0]) || !isValid(parts[1], parts[2])) {
            block(event, player,"You cannot use this command during a run!");
        }
    }

    /**
     * Turns {@code /srp pause} into {@code /srp <mode> pause} for the mode of the player's run.
     *
     * @return {@code true} if the command was handled here and needs no further checks
     */
    private boolean expandShortcut(PlayerCommandPreprocessEvent event, Player player, Speedrun run) {
        String[] parts = event.getMessage().substring(1).split(" ", 3);
        if (parts.length < 2 || !"srp".equalsIgnoreCase(parts[0])) return false;
        Optional<Action> action = Arrays.stream(Action.values())
                .filter(candidate -> candidate.name().equalsIgnoreCase(parts[1]))
                .findFirst();
        if (action.isEmpty() || !Action.SHORTCUTS.contains(action.get())) return false;
        if (run != null && action.get() == Action.START) {
            block(event, player, "You're already in a run.");
            return true;
        }
        Optional<GameMode> stoppedMode = run == null ? gameManager.stoppedRunMode(player) : Optional.empty();
        boolean anywhere = action.get() == Action.VIEW || action.get() == Action.PB || action.get() == Action.START
                || (stoppedMode.isPresent() && STOPPED_RUN_ACTIONS.contains(action.get()));
        if (run == null && !anywhere) {
            block(event, player, stoppedMode.isPresent()
                    ? "Your run is stopped. /srp resume to go back to it, or /srp surrender to end it."
                    : "You're not in a run.");
            return true;
        }
        GameMode mode = gameManager.shortcutMode(player);
        String rest = parts.length > 2 ? " " + parts[2] : "";
        event.setMessage("/srp " + mode.name().toLowerCase(Locale.ROOT) + " " + parts[1] + rest);
        return false;
    }

    // In the practice grounds, /srp leave and /srp reset mean the practice ones
    private void expandPractice(PlayerCommandPreprocessEvent event) {
        String[] parts = event.getMessage().substring(1).split(" ", 3);
        if (parts.length < 2 || !"srp".equalsIgnoreCase(parts[0])) return;
        if (!"leave".equalsIgnoreCase(parts[1]) && !"reset".equalsIgnoreCase(parts[1])) return;
        String rest = parts.length > 2 ? " " + parts[2] : "";
        event.setMessage("/srp practice " + parts[1].toLowerCase(Locale.ROOT) + rest);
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

    // The reset button in triangulation messages has to work mid-run
    private static boolean isTriangulationReset(String[] parts) {
        return parts.length >= 3 && "srp".equalsIgnoreCase(parts[0])
                && "triangulation".equalsIgnoreCase(parts[1]) && "reset".equalsIgnoreCase(parts[2]);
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
