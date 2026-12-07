package com.fx.srp.run;

import com.fx.srp.core.Mode;
import com.fx.srp.core.Phase;
import com.fx.srp.managers.util.LobbyKit;
import com.fx.srp.model.player.RunSnapshot;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.party.Parties;
import com.fx.srp.util.Buttons;
import com.fx.srp.util.Chat;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Stops solo and coop runs for later, parking their runners in the lobby. */
public final class Shelf {

    private static final String RESUME_OR_SURRENDER = "/srp resume to go back to it, or /srp surrender to end it.";
    public static final String IS_STOPPED = "Your run is stopped. " + RESUME_OR_SURRENDER;

    private final Runs runs;
    private final RunFlow flow;
    private final RunPause pause;
    private final Parties parties;

    public Shelf(Runs runs, RunFlow flow, RunPause pause, Parties parties) {
        this.runs = runs;
        this.flow = flow;
        this.pause = pause;
        this.parties = parties;
    }

    /** Stops the player's run for later; a battle ends instead. */
    public void stop(Player player) {
        UUID uuid = player.getUniqueId();
        Optional<Run> found = runs.active(uuid);
        if (found.isEmpty()) {
            Chat.error(player, runs.isStopped(uuid)
                    ? "Your run is already stopped. " + RESUME_OR_SURRENDER : RunFlow.NOT_IN_RUN);
            return;
        }
        Run run = found.get();
        if (!run.getMode().keepsPlace()) {
            flow.forfeitNow(run, player, "");
        } else if (run.isInProgress()) {
            shelve(run, player);
        } else {
            Chat.error(player, "The run hasn't started yet. Use /srp surrender to cancel it.");
        }
    }

    /** Ends the player's run for good, whether it is active or stopped. */
    public void surrender(Player player) {
        UUID uuid = player.getUniqueId();
        Optional<Run> active = runs.active(uuid);
        if (active.isPresent()) {
            flow.forfeitNow(active.get(), player, "surrendered");
            return;
        }
        Optional<Run> stopped = runs.stopped(uuid);
        if (stopped.isEmpty()) {
            Chat.error(player, RunFlow.NOT_IN_RUN);
            return;
        }
        release(stopped.get());
        flow.forfeitNow(stopped.get(), player, "surrendered");
    }

    /** Brings back the player's stopped run, paused, with everyone in it who is online. */
    public void resume(Player player) {
        Optional<Run> stopped = runs.stopped(player.getUniqueId());
        if (stopped.isEmpty()) {
            Chat.error(player, RunFlow.NOT_IN_RUN);
            return;
        }
        Run run = stopped.get();
        runs.forgetStopped(run);
        run.setPhase(Phase.PAUSED);
        runs.add(run);
        run.getRunners().forEach(runner -> Optional.ofNullable(Bukkit.getPlayer(runner.getUuid()))
                .ifPresent(online -> pause.rejoin(run, online)));
        run.getOnlinePlayers().forEach(online -> Chat.hint(online, player.getName() + ChatColor.YELLOW
                + " brought the run back. It's paused: /srp resume when everyone is ready."));
        runs.save();
    }

    /** Takes a stopped run off the shelf so it can be aborted. */
    public void release(Run run) {
        runs.forgetStopped(run);
        run.getRunners().forEach(runner -> {
            runner.clearSnapshot();
            Optional.ofNullable(Bukkit.getPlayer(runner.getUuid())).ifPresent(online -> {
                runner.rebind(online);
                runner.unfreeze();
            });
        });
        run.setPhase(Phase.PAUSED);
    }

    /** Refuses a new run while the player or their coop party has a stopped run. */
    public boolean refusesNewRun(Player player, Mode mode) {
        UUID uuid = player.getUniqueId();
        List<UUID> group = mode == Mode.COOP ? parties.partyOf(player).orElse(List.of(uuid)) : List.of(uuid);
        Optional<UUID> holder = group.stream().filter(runs::isStopped).findFirst();
        if (holder.isEmpty()) return false;
        if (holder.get().equals(uuid)) {
            player.spigot().sendMessage(stoppedMessage(ChatColor.RED + "Your run is stopped. Finish it first: "));
        } else {
            String name = runs.stopped(holder.get()).flatMap(run -> run.getRunner(holder.get()))
                    .map(Speedrunner::getName).orElse("Someone");
            Chat.hint(player, name + ChatColor.RED
                    + " has a stopped run. They need to /srp resume or /srp surrender it first.");
        }
        return true;
    }

    /** The text followed by Resume and Surrender buttons. */
    public static TextComponent stoppedMessage(String text) {
        TextComponent message = new TextComponent(text);
        message.addExtra(Buttons.of(ChatColor.GREEN + "[Resume]", "/srp resume"));
        message.addExtra(" ");
        message.addExtra(Buttons.of(ChatColor.RED + "[Surrender]", "/srp surrender"));
        return message;
    }

    private void shelve(Run run, Player by) {
        pause.hold(run);
        run.setPhase(Phase.STOPPED);
        runs.shelve(run);
        TextComponent message = stoppedMessage(ChatColor.GRAY + by.getName() + ChatColor.YELLOW
                + " stopped the run. It's saved: ");
        run.getRunners().forEach(runner -> park(runner, message));
        runs.save();
    }

    private static void park(Speedrunner runner, TextComponent message) {
        if (!runner.isOnline()) {
            runner.detach();
            return;
        }
        Player player = runner.getPlayer();
        runner.unfreeze();
        runner.setSnapshot(RunSnapshot.capture(player, player.getLocation()));
        runner.detach();
        player.leaveVehicle();
        player.teleport(LobbyKit.spawn());
        player.resetTitle();
        LobbyKit.apply(player);
        player.spigot().sendMessage(message);
    }
}
