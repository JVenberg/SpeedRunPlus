package com.fx.srp.managers.gamemodes;

import com.fx.srp.core.Phase;
import com.fx.srp.util.Chat;
import com.fx.srp.SpeedRunPlus;
import com.fx.srp.managers.GameManager;
import com.fx.srp.managers.util.WorldManager;
import com.fx.srp.run.Run;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.util.time.TimeFormatter;
import com.fx.srp.core.Mode;
import lombok.NonNull;
import com.fx.srp.core.RunClock;
import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.*;

/**
 * Manager responsible for handling all aspects of the Battle game mode (1v1 speedrun battles).
 *
 * <p>Responsibilities include:</p>
 * <ul>
 *     <li>Tracking pending battle requests and enforcing timeouts</li>
 *     <li>Starting and stopping {@link Run} instances</li>
 *     <li>Resetting player worlds and state</li>
 *     <li>Determining winners and results</li>
 * </ul>
 */
public class BattleManager extends MultiplayerGameModeManager {

    /**
     * Constructs a new BattleManager.
     *
     * @param plugin the main {@link SpeedRunPlus} plugin instance
     * @param gameManager the {@link GameManager} for run registration and player management
     * @param worldManager the {@link WorldManager} for creating and deleting worlds
     */
    public BattleManager(SpeedRunPlus plugin, GameManager gameManager, WorldManager worldManager) {
        super(plugin, gameManager, worldManager);
    }

    /* ==========================================================
     *                       ACCEPT BATTLE
     * ========================================================== */
    /**
     * Accepts a pending battle request and starts a {@link Run}.
     *
     * <p>Sets up a shared {@link RunClock}, captures player states, and more.</p>
     *
     * @param challengee the player accepting the request
     */
    @Override
    public void start(Player challengee) {
        Player challenger = getRequestSender(challengee);
        if (challenger == null) return;

        Speedrunner challengerSpeedrunner = new Speedrunner(challenger);
        Speedrunner challengeeSpeedrunner = new Speedrunner(challengee);
        Run battleSpeedrun = new Run(Mode.BATTLE, List.of(challengerSpeedrunner, challengeeSpeedrunner),
                new RunClock(0));
        gameManager.registerRun(battleSpeedrun);

        initializeRun(battleSpeedrun);

        Chat.info(challenger, "Creating the world...");
        Chat.info(challengee, "Creating the world...");
        worldManager.createWorldsForPlayers(List.of(challenger, challengee), null, sets -> {
            // Get the set of worlds (overworld, nether, end) for each of the two players
            WorldManager.WorldSet challengerWorldSet = sets.get(challenger.getUniqueId());
            WorldManager.WorldSet challengeeWorldSet = sets.get(challengee.getUniqueId());

            // Assign them the world sets
            challengerSpeedrunner.setWorldSet(challengerWorldSet);
            challengeeSpeedrunner.setWorldSet(challengeeWorldSet);

            // Freeze the players
            challengerSpeedrunner.freeze();
            challengeeSpeedrunner.freeze();

            // Teleport players
            challenger.teleport(challengerSpeedrunner.getWorldSet().getSpawn());
            challengee.teleport(challengeeSpeedrunner.getWorldSet().getSpawn());

            // Reset players' state (health, hunger, inventory, etc.)
            challengerSpeedrunner.resetState();
            challengeeSpeedrunner.resetState();

            startCountdown(battleSpeedrun, List.of(challengerSpeedrunner, challengeeSpeedrunner));
        });
    }

    /* ==========================================================
     *                       RESET BATTLE
     * ========================================================== */
    /**
     * Resets the worlds and state of a player in a {@link Run}.
     *
     * <p>Teleports the player, recreates worlds, and restores state.</p>
     *
     * @param player the player requesting the reset
     */
    @Override
    public void reset(Player player) {
        // If not already in a speedrun
        Optional<Run> optional = gameManager.getActiveRun(player).filter(run -> run.getMode() == Mode.BATTLE);
        if (optional.isEmpty()) {
            Chat.error(player, "You are not in a speedrun!");
            return;
        }

        // Get the run
        Run battleSpeedrun = optional.get();

        // Get the speedrunner trying to reset
        Optional<Speedrunner> speedrunner = gameManager.getRunner(player);
        if (speedrunner.isEmpty()) return;

        Chat.info(player, "Resetting the world...");

        recreateWorldsForReset(battleSpeedrun, speedrunner.get(), () -> {});
    }

    /* ==========================================================
     *                       STOP BATTLE
     * ========================================================== */
    /**
     * Stops a {@link Run}, showing results to both players.
     *
     * <p>Displays titles with winner/loser information and formatted run time.
     * Calls {@link GameModeManager#finishRun} for cleanup.</p>
     *
     * @param winner the player who won
     */
    @Override
    public void stop(@NonNull Player winner) {
        // If not already in a speedrun
        Optional<Run> optional = gameManager.getActiveRun(winner).filter(run -> run.getMode() == Mode.BATTLE);
        if (optional.isEmpty()) {
            Chat.error(winner, "You are not in a speedrun!");
            return;
        }

        // Get the run
        Run battleSpeedrun = optional.get();

        // Update the state
        battleSpeedrun.setPhase(Phase.FINISHED);

        // Get the final time
        String formattedTime = new TimeFormatter(battleSpeedrun.getClock().elapsedMs())
                .withHours()
                .withSuperscriptMs()
                .format();

        // Announce winner and loser (with times)
        winner.sendTitle(
                ChatColor.GREEN + "You won! ",
                ChatColor.GREEN + "With a time of: " +
                        ChatColor.ITALIC + ChatColor.GRAY + formattedTime,
                10,
                140,
                20
        );
        getOpponent(battleSpeedrun, winner).sendTitle(
                ChatColor.RED + "You lost! ",
                ChatColor.GRAY + winner.getName() +
                        ChatColor.RED + " won with a time of: " +
                        ChatColor.ITALIC + ChatColor.GRAY + formattedTime,
                10,
                140,
                20
        );

        finishRun(battleSpeedrun, 200);
    }

    /* ==========================================================
     *                       ABORT BATTLE
     * ========================================================== */
    @Override
    public void abort(@NonNull Run run, CommandSender sender, String reason) {
        Run battleSpeedrun = run;

        // If the sender is a participant, the opponent wins
        List<Player> players = gameManager.getAllPlayersInRun(run);
        if (sender instanceof Player && players.contains((Player) sender)) {
            // Determine winner and loser
            Player challenger = battleSpeedrun.getLeader().getPlayer();
            Player challengee = battleSpeedrun.getRunners().get(1).getPlayer();
            Player winner = sender.equals(challenger) ? challengee : challenger;

            // End the battleSpeedrun
            stop(winner);
            return;
        }

        // Otherwise fall back to the default abort
        super.abort(run, sender, reason);
    }

    /* ==========================================================
     *                       HELPERS
     * ========================================================== */
    private Player getOpponent(Run battleSpeedrun, Player player) {
        Player challenger = battleSpeedrun.getLeader().getPlayer();
        if (challenger.equals(player)) return battleSpeedrun.getRunners().get(1).getPlayer();
        return challenger;
    }
}
