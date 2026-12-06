package com.fx.srp.util.ui;

import com.fx.srp.util.time.TimeFormatter;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.apache.commons.lang.time.StopWatch;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Score;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.DisplaySlot;

import java.util.List;

/**
 * Utility class for creating and updating scoreboard-based timers for players.
 * <p>
 * This class allows displaying a live timer on a player's sidebar using
 * {@link Scoreboard} and {@link Team}.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class TimerUtil {

    private static final String TIMER_OBJECTIVE_ID = "SRP_TIMER";
    private static final String TIMER_OBJECTIVE_CRITERIA = "dummy";
    private static final String TIMER_TITLE = "Timer";
    private static final String TEAM_ID = "SRP_TEAM";
    private static final String TEAM_SIDEBAR_ANCHOR = "§a";
    private static final String TEAM_TIMER_ANCHOR = "§f";
    private static final String LINE_TEAM_PREFIX = "SRP_L";
    public static final int MAX_LINES = 14;
    private static final int MAX_AFFIX_LENGTH = 64;

    /**
     * Creates a timer for multiple players.
     *
     * @param players   the list of {@code Player}s to add timers for
     * @param stopwatch the {@link StopWatch} used to track the timer
     */
    public static void createTimer(List<Player> players, StopWatch stopwatch) {
        players.forEach(player -> createTimer(player, stopwatch));
    }

    // Create a time objective on a given player's scoreboard
    private static void createTimer(Player player, StopWatch stopWatch) {
        if (player == null || !player.isOnline()) return;

        // Get the player's scoreboard and the timer within it, exit prematurely if it already exists
        Scoreboard scoreboard = player.getScoreboard();
        Objective timer = scoreboard.getObjective(TIMER_OBJECTIVE_ID);
        if (timer != null) return;

        // Create the timer
        timer = scoreboard.registerNewObjective(TIMER_OBJECTIVE_ID, TIMER_OBJECTIVE_CRITERIA, TIMER_TITLE);
        timer.setDisplaySlot(DisplaySlot.SIDEBAR);

        // Use a team to present the timer
        Team team = scoreboard.getTeam(TEAM_ID);
        if (team == null) team = scoreboard.registerNewTeam(TEAM_ID);
        team.addEntry(TEAM_SIDEBAR_ANCHOR); // Anchoring the team to the sidebar
        team.setPrefix("");
        team.setSuffix(TEAM_TIMER_ANCHOR + new TimeFormatter(stopWatch).withHours().withSuperscriptMs().format());

        // Set the (team) timer
        timer.getScore(TEAM_SIDEBAR_ANCHOR).setScore(MAX_LINES);
    }

    /**
     * Updates an existing timer for a player.
     * <p>
     * If the player is {@code null}, offline, or does not have a team with the timer ID, this method does nothing.
     *
     * @param player    the {@code Player} whose timer should be updated
     * @param stopWatch the {@link StopWatch} used to track the timer
     */
    public static void updateTimer(Player player, StopWatch stopWatch) {
        if (player == null || !player.isOnline()) return;

        // Get the player's scoreboard and their team, exit prematurely if it does not already exist
        Team team = player.getScoreboard().getTeam(TEAM_ID);
        if (team == null) return;

        // Update the timer
        team.setSuffix(TEAM_TIMER_ANCHOR +  new TimeFormatter(stopWatch).withHours().withSuperscriptMs().format());
    }

    /** Shows or hides the player's timer sidebar. */
    public static void setVisible(Player player, boolean visible) {
        if (player == null || !player.isOnline()) return;
        Objective timer = player.getScoreboard().getObjective(TIMER_OBJECTIVE_ID);
        if (timer == null) return;
        DisplaySlot slot = visible ? DisplaySlot.SIDEBAR : null;
        if (timer.getDisplaySlot() != slot) timer.setDisplaySlot(slot);
    }

    /** Titles the sidebar "Paused" while the run is paused. */
    public static void setPaused(Player player, boolean paused) {
        if (player == null || !player.isOnline()) return;
        Objective timer = player.getScoreboard().getObjective(TIMER_OBJECTIVE_ID);
        if (timer == null) return;
        timer.setDisplayName(paused ? ChatColor.YELLOW + "Paused" : TIMER_TITLE);
    }

    /**
     * Shows lines under the timer, replacing any lines shown before.
     *
     * @param player the {@code Player} whose sidebar to update
     * @param lines  the lines to show, at most {@value #MAX_LINES}
     */
    public static void setLines(Player player, List<String> lines) {
        if (player == null || !player.isOnline()) return;
        Scoreboard scoreboard = player.getScoreboard();
        Objective timer = scoreboard.getObjective(TIMER_OBJECTIVE_ID);
        if (timer == null) return;

        for (int i = 0; i < MAX_LINES; i++) {
            String entry = ChatColor.values()[i].toString() + ChatColor.RESET;
            if (i >= lines.size()) {
                if (timer.getScore(entry).isScoreSet()) scoreboard.resetScores(entry);
                continue;
            }

            Team team = scoreboard.getTeam(LINE_TEAM_PREFIX + i);
            if (team == null) {
                team = scoreboard.registerNewTeam(LINE_TEAM_PREFIX + i);
                team.addEntry(entry);
            }

            String text = lines.get(i);
            String prefix = text.length() > MAX_AFFIX_LENGTH ? text.substring(0, MAX_AFFIX_LENGTH) : text;
            if (prefix.endsWith(String.valueOf(ChatColor.COLOR_CHAR))) prefix = prefix.substring(0, prefix.length() - 1);
            String rest = text.substring(prefix.length());
            String suffix = rest.isEmpty() ? "" : ChatColor.getLastColors(prefix) + rest;
            if (suffix.length() > MAX_AFFIX_LENGTH) suffix = suffix.substring(0, MAX_AFFIX_LENGTH);

            if (!prefix.equals(team.getPrefix())) team.setPrefix(prefix);
            if (!suffix.equals(team.getSuffix())) team.setSuffix(suffix);

            Score score = timer.getScore(entry);
            int value = MAX_LINES - 1 - i;
            if (!score.isScoreSet() || score.getScore() != value) score.setScore(value);
        }
    }
}

