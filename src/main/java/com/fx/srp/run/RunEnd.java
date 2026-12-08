package com.fx.srp.run;

import com.fx.srp.core.Mode;
import com.fx.srp.core.Phase;
import com.fx.srp.managers.util.WorldManager;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.util.Tasks;
import com.fx.srp.util.time.TimeFormatter;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Ends runs: wins, battle places, forfeits and aborts, then sends everyone back to the lobby. */
final class RunEnd {

    private static final long WIN_DELAY_TICKS = 200L;

    private final Runs runs;
    private final WorldManager worlds;
    private final Sidebar sidebar;

    RunEnd(Runs runs, WorldManager worlds, Sidebar sidebar) {
        this.runs = runs;
        this.worlds = worlds;
        this.sidebar = sidebar;
    }

    /** Shows the winner their time; a duel's other racer lost; bigger battles race for places. */
    void win(Run run, Player winner) {
        if (run.racesForPlaces()) {
            place(run, winner);
            return;
        }
        run.setPhase(Phase.FINISHED);
        String time = titleTime(run.getClock().elapsedMs());
        run.getOnlinePlayers().forEach(player -> {
            if (run.getMode() == Mode.BATTLE && !player.equals(winner)) {
                player.sendTitle(ChatColor.RED + "You lost! ",
                        ChatColor.GRAY + winner.getName() + ChatColor.RED + " won with a time of: " + time,
                        10, 140, 20);
            } else {
                player.sendTitle(ChatColor.GREEN + "You won! ", ChatColor.GREEN + "With a time of: " + time,
                        10, 140, 20);
            }
        });
        finish(run, WIN_DELAY_TICKS);
    }

    private static String titleTime(long elapsedMs) {
        return ChatColor.ITALIC + "" + ChatColor.GRAY
                + new TimeFormatter(elapsedMs).withHours().withSuperscriptMs().format();
    }

    // The racer takes the next place and leaves; the battle ends when nobody is racing
    private void place(Run run, Player racer) {
        long elapsed = run.getClock().elapsedMs();
        Standings standings = run.getStandings();
        int rank = standings.place(racer.getUniqueId(), elapsed);
        String place = Standings.ordinal(rank);
        racer.sendTitle(rank == 1 ? ChatColor.GREEN + "You won! " : ChatColor.YELLOW + "You placed " + place,
                ChatColor.GREEN + "With a time of: " + titleTime(elapsed), 10, 140, 20);
        standings.tell(ChatColor.GOLD + racer.getName() + ChatColor.YELLOW + " takes " + place
                + " place with a time of " + ChatColor.WHITE + new TimeFormatter(elapsed).withHours().format()
                + ChatColor.YELLOW + "." + standings.stillRacing());
        if (standings.racing().isEmpty()) finish(run, WIN_DELAY_TICKS);
        else Tasks.later(() -> release(run, racer.getUniqueId()), WIN_DELAY_TICKS);
    }

    // A duel's other racer wins; in bigger battles the racer leaves, the rest race on
    private void knockOut(Run run, Player racer, String reason) {
        if (run.getPhase() == Phase.FINISHED) return;
        Standings standings = run.getStandings();
        boolean wasRacing = standings.out(racer.getUniqueId());
        if (run.racesForPlaces()) {
            if (wasRacing) standings.tell(ChatColor.GOLD + racer.getName() + ChatColor.YELLOW + " is out"
                    + (reason.isEmpty() ? "" : " (" + reason + ")") + "." + standings.stillRacing());
            release(run, racer.getUniqueId());
        }
        Optional<Speedrunner> last = standings.lastStanding().flatMap(run::getRunner);
        if (last.isPresent()) win(run, last.get().getPlayer());
        else if (standings.racing().isEmpty()) finish(run, 0L);
    }

    // Sends a racer who is done to the lobby while the battle goes on
    private void release(Run run, UUID uuid) {
        Optional<Speedrunner> runner = run.getRunner(uuid);
        if (run.getPhase() == Phase.FINISHED || runner.isEmpty() || !run.removeRunner(runner.get())) return;
        runs.removePlayer(uuid);
        sendToLobby(List.of(runner.get()));
    }

    /** Ends the run without a winner; an empty reason gives none. */
    void abort(Run run, String reason) {
        end(run, "", reason);
    }

    /** Aborts the run and frees its runners at once. */
    void abortNow(Run run, String reason) {
        abort(run, reason);
        runs.remove(run);
    }

    /** Forfeits the run, freeing its runners at once if it ended. */
    void forfeitNow(Run run, Player by, String reason) {
        forfeit(run, by, reason);
        if (run.getPhase() == Phase.FINISHED) runs.remove(run);
    }

    /** Ends the run because a player gave up or left; a battler is out instead. */
    void forfeit(Run run, Player by, String reason) {
        if (run.getMode() == Mode.BATTLE && run.getRunner(by.getUniqueId()).isPresent()) knockOut(run, by, reason);
        else end(run, " by: " + ChatColor.WHITE + by.getName(), reason);
    }

    private void end(Run run, String by, String reason) {
        String message = ChatColor.RED + "Your run has been aborted" + by
                + (reason.isEmpty() ? "!" : ChatColor.RED + ", reason: " + ChatColor.WHITE + reason);
        run.getOnlinePlayers().forEach(player -> player.sendMessage(message));
        finish(run, 0L);
    }

    private void finish(Run run, long delayTicks) {
        run.setPhase(Phase.FINISHED);
        sidebar.close(run);
        if (run.racesForPlaces()) run.getStandings().lines().forEach(run.getStandings()::tell);
        Tasks.later(() -> cleanUp(run), delayTicks);
    }

    private void cleanUp(Run run) {
        run.getClock().pause();
        run.cancelAll();
        sendToLobby(run.getRunners());
        runs.remove(run);
        runs.save();
    }

    private void sendToLobby(List<Speedrunner> runners) {
        runners.forEach(Speedrunner::freeze);
        worlds.deleteWorldsForPlayers(runners, () -> { });
        Tasks.run(() -> runners.forEach(runner -> {
            runner.restoreState();
            runner.unfreeze();
        }));
    }
}
